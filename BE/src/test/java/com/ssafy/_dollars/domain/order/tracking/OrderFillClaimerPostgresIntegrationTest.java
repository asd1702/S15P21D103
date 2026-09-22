package com.ssafy._dollars.domain.order.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 추적할 주문을 여러 서버가 나눠 가지는지 PostgreSQL 에서 확인한다.
 * TEST_POSTGRES_URL 이 있을 때만 돈다.
 */
@SpringBootTest
@ActiveProfiles("postgres-smoke")
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
class OrderFillClaimerPostgresIntegrationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 21, 1, 0);
    private static final LocalDateTime STALE_BEFORE = NOW.minusSeconds(10);
    private static final LocalDateTime SINCE = NOW.minusDays(3);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private OrderFillClaimer claimer;

    private String suffix;
    private Long userId;
    private Long chatId;

    @BeforeEach
    void setUp() {
        // 이전 테스트가 남긴 열린 주문이 섞이지 않게 추적 대상에서 뺀다.
        jdbcTemplate.update("update order_executions set fill_status = 'FILLED' where status = 'SUBMITTED'");
        suffix = UUID.randomUUID().toString().substring(0, 8);
        userId = jdbcTemplate.queryForObject(
                "insert into users(provider, provider_user_id, user_name, role, created_at, updated_at) "
                        + "values ('GOOGLE', ?, 'fill claim test', 'USER', ?, ?) returning user_id",
                Long.class, "fill-claim-" + suffix, NOW, NOW);
        chatId = jdbcTemplate.queryForObject(
                "insert into chats(user_id, chat_title, created_at, updated_at, is_deleted) "
                        + "values (?, 'fill claim', ?, ?, false) returning chat_id",
                Long.class, userId, NOW, NOW);
    }

    @Test
    void claimsOnlyOpenStaleRecentOrdersAndMarksThem() {
        String open = execution("open", "SUBMITTED", null, null, NOW.minusHours(1));
        execution("recent", "SUBMITTED", "PENDING", NOW.minusSeconds(5), NOW.minusHours(1));
        execution("filled", "SUBMITTED", "FILLED", NOW.minusMinutes(1), NOW.minusHours(1));
        execution("old", "SUBMITTED", null, null, NOW.minusDays(5));
        execution("unknown", "UNKNOWN", null, null, NOW.minusHours(1));

        List<String> claimed = claimer.claim(NOW, STALE_BEFORE, SINCE, 20);

        assertThat(claimed).containsExactly(open);
        assertThat(jdbcTemplate.queryForObject(
                "select fill_checked_at from order_executions where execution_id = ?", LocalDateTime.class, open))
                .isEqualTo(NOW);
        // 방금 고른 주문은 확인 간격이 지나기 전까지 다시 고르지 않는다.
        assertThat(claimer.claim(NOW, STALE_BEFORE, SINCE, 20)).isEmpty();
    }

    @Test
    void anotherServerSkipsRowsAlreadyBeingClaimed() throws Exception {
        String first = execution("first", "SUBMITTED", null, null, NOW.minusHours(2));
        String second = execution("second", "SUBMITTED", null, null, NOW.minusHours(1));

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService otherServer = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder = otherServer.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForList(
                        "select execution_id from order_executions where execution_id = ? for update", first);
                locked.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            List<String> claimed = claimer.claim(NOW, STALE_BEFORE, SINCE, 20);

            assertThat(claimed).containsExactly(second);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            otherServer.shutdownNow();
        }
    }

    private String execution(String name, String status, String fillStatus, LocalDateTime checkedAt,
                             LocalDateTime submittedAt) {
        String approvalId = "fill-claim-" + name + "-" + suffix;
        Long messageId = jdbcTemplate.queryForObject(
                "insert into messages(chat_id, role, content, created_at, updated_at, is_deleted) "
                        + "values (?, 'ASSISTANT', 'fill claim', ?, ?, false) returning message_id",
                Long.class, chatId, NOW, NOW);
        jdbcTemplate.update(
                "insert into order_approvals(approval_id, user_id, chat_id, message_id, environment, symbol, "
                        + "stock_name, side, quantity, order_type, price, estimated_amount, is_estimate, "
                        + "is_full_sell, warnings, expires_at, status, created_at, updated_at) "
                        + "values (?, ?, ?, ?, 'DEMO', '005930', '삼성전자', 'BUY', 1, 'LIMIT', 70000, 70000, "
                        + "false, false, '[]', ?, 'APPROVED', ?, ?)",
                approvalId, userId, chatId, messageId, NOW.plusMinutes(5), NOW, NOW);
        String executionId = UUID.randomUUID().toString();
        jdbcTemplate.update(
                "insert into order_executions(execution_id, approval_id, user_id, account_id, environment, "
                        + "broker_code, status, external_order_id, fill_status, fill_checked_at, requested_at, "
                        + "submitted_at, created_at, updated_at) "
                        + "values (?, ?, ?, 1, 'demo', 'KIS', ?, ?, ?, ?, ?, ?, ?, ?)",
                executionId, approvalId, userId, status,
                "SUBMITTED".equals(status) ? "00163" + name.length() : null,
                fillStatus, checkedAt, submittedAt, submittedAt, NOW, NOW);
        return executionId;
    }
}
