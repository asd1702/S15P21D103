package com.ssafy._dollars.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.ssafy._dollars.domain.account.crypto.CredentialEncryptionKeyRegistry;
import com.ssafy._dollars.domain.account.crypto.CredentialField;
import com.ssafy._dollars.domain.account.crypto.KisCredentialCrypto;
import com.ssafy._dollars.domain.account.resilience.RedisTokenCacheCleanupExecutionResult;
import com.ssafy._dollars.domain.account.resilience.RedisTokenCacheResilienceExecutor;
import com.ssafy._dollars.domain.account.service.AccountDisconnectService;
import com.ssafy._dollars.domain.account.service.KisTokenRefreshService;
import com.ssafy._dollars.domain.investment_bank.client.KisOrderClient;
import com.ssafy._dollars.domain.order.dto.response.OrderExecutionResponse;
import com.ssafy._dollars.domain.order.entity.OrderExecutionStatus;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * PostgreSQL-only regression for the execution reservation race. It is skipped
 * unless TEST_POSTGRES_URL points at an explicitly supplied smoke database.
 */
@SpringBootTest
@ActiveProfiles("postgres-smoke")
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
class OrderExecutionPostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderExecutionService orderExecutionService;

    @Autowired
    private AccountDisconnectService accountDisconnectService;

    @Autowired
    private Clock clock;

    @Autowired
    private CredentialEncryptionKeyRegistry keyRegistry;

    @Autowired
    private KisCredentialCrypto crypto;

    @MockitoBean
    private KisTokenRefreshService tokenRefreshService;

    @MockitoBean
    private KisOrderClient orderClient;

    @MockitoBean
    private RedisTokenCacheResilienceExecutor redisResilience;

    private Long userId;
    private Integer accountId;
    private Integer ibId;
    private String approvalId;

    @BeforeEach
    void setUpFixture() {
        reset(tokenRefreshService, orderClient, redisResilience);
        given(redisResilience.executeDelete(any()))
                .willReturn(RedisTokenCacheCleanupExecutionResult.ALREADY_ABSENT);
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneId.systemDefault()).withNano(0);
        String suffix = UUID.randomUUID().toString();
        String providerUserId = "execution-lock-test-" + suffix;
        approvalId = "execution-lock-" + suffix;

        userId = jdbcTemplate.queryForObject(
                "insert into users(provider, provider_user_id, user_name, role, created_at, updated_at) "
                        + "values ('GOOGLE', ?, 'Execution lock test user', 'USER', ?, ?) returning user_id",
                Long.class,
                providerUserId,
                now,
                now
        );
        ibId = jdbcTemplate.queryForObject(
                "insert into ibs(ib_name, ib_code) values ('KIS', 'KIS') returning ib_id",
                Integer.class
        );

        String keyId = keyRegistry.currentKeyId();
        byte[] key = keyRegistry.currentKey();
        byte[] encryptedAppKey = crypto.encrypt(key, "app-key", userId, ibId, "demo", "01", keyId,
                CredentialField.APP_KEY);
        byte[] encryptedSecretKey = crypto.encrypt(key, "secret-key", userId, ibId, "demo", "01", keyId,
                CredentialField.SECRET_KEY);
        byte[] encryptedAccountNumber = crypto.encrypt(key, "01234567", userId, ibId, "demo", "01", keyId,
                CredentialField.ACCOUNT_NUMBER);
        accountId = jdbcTemplate.queryForObject(
                "insert into accounts(user_id, ib_id, trading_environment, account_product_code, "
                        + "encrypted_app_key, encrypted_secret_key, encrypted_account_number, "
                        + "encryption_format_version, encryption_key_id, created_at, updated_at) "
                        + "values (?, ?, 'demo', '01', ?, ?, ?, 1, ?, ?, ?) returning account_id",
                Integer.class,
                userId,
                ibId,
                encryptedAppKey,
                encryptedSecretKey,
                encryptedAccountNumber,
                keyId,
                now,
                now
        );

        Long chatId = jdbcTemplate.queryForObject(
                "insert into chats(user_id, chat_title, created_at, updated_at, is_deleted) "
                        + "values (?, 'Execution lock test chat', ?, ?, false) returning chat_id",
                Long.class,
                userId,
                now,
                now
        );
        Long messageId = jdbcTemplate.queryForObject(
                "insert into messages(chat_id, role, content, created_at, updated_at, is_deleted) "
                        + "values (?, 'ASSISTANT', 'Execution lock test message', ?, ?, false) returning message_id",
                Long.class,
                chatId,
                now,
                now
        );
        jdbcTemplate.update(
                "insert into order_approvals(approval_id, user_id, chat_id, message_id, environment, "
                        + "symbol, stock_name, side, quantity, order_type, price, estimated_amount, "
                        + "is_estimate, reference_price, worst_case_amount, is_full_sell, profit_loss, "
                        + "profit_loss_rate, warnings, expires_at, status, created_at, updated_at) "
                        + "values (?, ?, ?, ?, 'DEMO', '005930', 'Test', 'BUY', 1, 'LIMIT', 100, 100, "
                        + "false, 100, null, false, null, null, '[]', ?, 'APPROVED', ?, ?)",
                approvalId,
                userId,
                chatId,
                messageId,
                now.plusMinutes(10),
                now,
                now
        );

        given(tokenRefreshService.refresh(userId)).willReturn("access-token");
    }

    @AfterEach
    void tearDownFixture() {
        if (approvalId == null) {
            return;
        }
        jdbcTemplate.update("delete from order_executions where approval_id = ?", approvalId);
        jdbcTemplate.update("delete from order_approvals where approval_id = ?", approvalId);
        jdbcTemplate.update("delete from accounts where account_id = ?", accountId);
        jdbcTemplate.update("delete from users where user_id = ?", userId);
        jdbcTemplate.update("delete from ibs where ib_id = ?", ibId);
    }

    @Test
    void concurrentExecutionReservationCallsKisOnce() throws Exception {
        CountDownLatch workersReady = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch kisEntered = new CountDownLatch(1);
        CountDownLatch releaseKis = new CountDownLatch(1);
        doAnswer(invocation -> {
            kisEntered.countDown();
            assertThat(releaseKis.await(10, TimeUnit.SECONDS)).isTrue();
            return KisOrderClient.KisOrderResult.submitted("broker-order-1");
        }).when(orderClient).placeOrder(any());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<OrderExecutionResponse> first = executor.submit(
                    () -> executeConcurrently(workersReady, start));
            Future<OrderExecutionResponse> second = executor.submit(
                    () -> executeConcurrently(workersReady, start));
            assertThat(workersReady.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(kisEntered.await(20, TimeUnit.SECONDS)).isTrue();
            releaseKis.countDown();

            assertThat(first.get(20, TimeUnit.SECONDS)).isNotNull();
            assertThat(second.get(20, TimeUnit.SECONDS)).isNotNull();
        } finally {
            releaseKis.countDown();
            executor.shutdownNow();
        }

        verify(orderClient, times(1)).placeOrder(any());
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_executions where approval_id = ?",
                Long.class,
                approvalId
        )).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
                "select status from order_executions where approval_id = ?",
                String.class,
                approvalId
        )).isEqualTo(OrderExecutionStatus.SUBMITTED.name());
    }

    @Test
    void orderSubmissionHoldsUserLockWhileDisconnectWaitsAndHistorySurvives() throws Exception {
        CountDownLatch kisEntered = new CountDownLatch(1);
        CountDownLatch releaseKis = new CountDownLatch(1);
        AtomicBoolean transactionActiveDuringKis = new AtomicBoolean(true);
        doAnswer(invocation -> {
            transactionActiveDuringKis.set(TransactionSynchronizationManager.isActualTransactionActive());
            kisEntered.countDown();
            assertThat(releaseKis.await(10, TimeUnit.SECONDS)).isTrue();
            return KisOrderClient.KisOrderResult.submitted("broker-order-coordinated");
        }).when(orderClient).placeOrder(any());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<OrderExecutionResponse> order = executor.submit(
                    () -> orderExecutionService.execute(userId, approvalId));
            assertThat(kisEntered.await(20, TimeUnit.SECONDS)).isTrue();

            Future<com.ssafy._dollars.domain.account.service.AccountDisconnectResult> disconnect = executor.submit(
                    () -> accountDisconnectService.disconnect(userId));
            Thread.sleep(100);
            assertThat(disconnect).isNotDone();

            releaseKis.countDown();
            assertThat(order.get(20, TimeUnit.SECONDS).status())
                    .isEqualTo(OrderExecutionStatus.SUBMITTED);
            assertThat(disconnect.get(20, TimeUnit.SECONDS).disconnected()).isTrue();
        } finally {
            releaseKis.countDown();
            executor.shutdownNow();
        }

        assertThat(transactionActiveDuringKis).isFalse();
        verify(orderClient, times(1)).placeOrder(any());
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from accounts where account_id = ?", Long.class, accountId
        )).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_executions where approval_id = ?", Long.class, approvalId
        )).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
                "select status from order_executions where approval_id = ?", String.class, approvalId
        )).isEqualTo(OrderExecutionStatus.SUBMITTED.name());
    }

    @Test
    void disconnectWinningAfterReservePreventsKisCall() throws Exception {
        CountDownLatch tokenEntered = new CountDownLatch(1);
        CountDownLatch releaseToken = new CountDownLatch(1);
        doAnswer(invocation -> {
            tokenEntered.countDown();
            assertThat(releaseToken.await(10, TimeUnit.SECONDS)).isTrue();
            return "access-token";
        }).when(tokenRefreshService).refresh(userId);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<OrderExecutionResponse> order = executor.submit(
                    () -> orderExecutionService.execute(userId, approvalId));
            assertThat(tokenEntered.await(20, TimeUnit.SECONDS)).isTrue();

            assertThat(accountDisconnectService.disconnect(userId).disconnected()).isTrue();
            releaseToken.countDown();

            assertThat(order.get(20, TimeUnit.SECONDS).status())
                    .isEqualTo(OrderExecutionStatus.REJECTED);
        } finally {
            releaseToken.countDown();
            executor.shutdownNow();
        }

        verify(orderClient, times(0)).placeOrder(any());
        assertThat(jdbcTemplate.queryForObject(
                "select failure_code from order_executions where approval_id = ?", String.class, approvalId
        )).isEqualTo("ACCOUNT_NOT_AVAILABLE");
    }

    private OrderExecutionResponse executeConcurrently(
            CountDownLatch workersReady,
            CountDownLatch start
    ) throws InterruptedException {
        workersReady.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return orderExecutionService.execute(userId, approvalId);
    }
}
