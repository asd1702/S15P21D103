package com.ssafy._dollars.domain.chat.service;

import com.ssafy._dollars.domain.chat.dto.response.ChatResponse;
import com.ssafy._dollars.domain.chat.dto.response.MessageResponse;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Client-id idempotency against real PostgreSQL: the partial unique indexes, ON CONFLICT
 * and the chat row lock are what make retries and concurrent duplicates safe, and none
 * of them exist in the H2 or mock tests.
 */
@SpringBootTest
@ActiveProfiles("postgres-smoke")
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
class ChatIdempotencyPostgresIntegrationTest {

    private static final int CONCURRENCY = 8;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ChatService chatService;

    @Autowired
    private MessageService messageService;

    @Autowired
    private Clock clock;

    private final List<Long> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        userIds.add(newUser());
    }

    @AfterEach
    void tearDown() {
        for (Long userId : userIds) {
            // outbox_events has no foreign key, so the user cascade leaves these PENDING
            // rows behind for other tests' relay claims to pick up.
            jdbcTemplate.update(
                    "delete from outbox_events where aggregate_type = 'AI_JOB' and aggregate_id in ("
                            + "select j.ai_job_id from ai_jobs j join chats c on c.chat_id = j.chat_id "
                            + "where c.user_id = ?)",
                    userId);
            jdbcTemplate.update("delete from users where user_id = ?", userId);
        }
    }

    @Test
    @DisplayName("같은 요청 ID로 채팅을 두 번 만들면 채팅은 하나이고 같은 chatId를 돌려준다")
    void chatCreateRetryReturnsSameChat() {
        Long userId = userIds.get(0);
        UUID requestId = UUID.randomUUID();

        ChatResponse first = chatService.create(userId, "삼성전자 분석해줘", requestId);
        ChatResponse retry = chatService.create(userId, "삼성전자 분석해줘", requestId);

        assertThat(retry.chatId()).isEqualTo(first.chatId());
        assertThat(retry.clientRequestId()).isEqualTo(requestId);
        assertThat(chatCount(userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 요청 ID로 동시에 채팅을 만들어도 채팅은 하나다")
    void concurrentChatCreatesStoreOneChat() throws Exception {
        Long userId = userIds.get(0);
        UUID requestId = UUID.randomUUID();

        List<ChatResponse> responses = runConcurrently(() -> chatService.create(userId, "동시 요청", requestId));

        assertThat(responses).extracting(ChatResponse::chatId).containsOnly(responses.get(0).chatId());
        assertThat(chatCount(userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 사용자가 같은 UUID를 보내면 각자 저장된다")
    void sameUuidFromAnotherUserIsIndependent() {
        Long otherUserId = newUser();
        userIds.add(otherUserId);
        UUID requestId = UUID.randomUUID();

        ChatResponse mine = chatService.create(userIds.get(0), "첫 질문", requestId);
        ChatResponse theirs = chatService.create(otherUserId, "첫 질문", requestId);

        assertThat(theirs.chatId()).isNotEqualTo(mine.chatId());
    }

    @Test
    @DisplayName("같은 ID로 메시지를 재전송하면 AI 작업이 진행 중이어도 메시지와 AI 작업은 하나다")
    void messageRetryWhileAiJobActiveStoresOneMessageAndJob() {
        Long userId = userIds.get(0);
        Long chatId = newChat(userId);
        UUID messageId = UUID.randomUUID();

        MessageResponse first = messageService.send(userId, chatId, "삼성전자 분석해줘", messageId);
        MessageResponse retry = messageService.send(userId, chatId, "삼성전자 분석해줘", messageId);

        assertThat(retry.messageId()).isEqualTo(first.messageId());
        assertThat(retry.clientMessageId()).isEqualTo(messageId);
        assertThat(userMessageCount(chatId)).isEqualTo(1);
        assertThat(aiJobCount(chatId)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 ID로 동시에 메시지를 보내도 메시지와 AI 작업은 하나다")
    void concurrentMessageSendsStoreOneMessageAndJob() throws Exception {
        Long userId = userIds.get(0);
        Long chatId = newChat(userId);
        UUID messageId = UUID.randomUUID();

        List<MessageResponse> responses = runConcurrently(
                () -> messageService.send(userId, chatId, "동시 전송", messageId));

        assertThat(responses).extracting(MessageResponse::messageId).containsOnly(responses.get(0).messageId());
        assertThat(userMessageCount(chatId)).isEqualTo(1);
        assertThat(aiJobCount(chatId)).isEqualTo(1);
    }

    @Test
    @DisplayName("ID 없이 보내면 기존처럼 AI 작업 진행 중에는 CHAT_AI_JOB_IN_PROGRESS")
    void messageWithoutIdKeepsInProgressRule() {
        Long userId = userIds.get(0);
        Long chatId = newChat(userId);
        messageService.send(userId, chatId, "첫 질문", null);

        assertThatThrownBy(() -> messageService.send(userId, chatId, "첫 질문", null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CHAT_AI_JOB_IN_PROGRESS);
        assertThat(userMessageCount(chatId)).isEqualTo(1);
    }

    private <T> List<T> runConcurrently(Callable<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < CONCURRENCY; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Long newUser() {
        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        return jdbcTemplate.queryForObject(
                "insert into users(provider, provider_user_id, user_name, role, created_at, updated_at) "
                        + "values ('GOOGLE', ?, 'idempotency user', 'USER', ?, ?) returning user_id",
                Long.class, "idempotency-" + UUID.randomUUID(), now, now);
    }

    private Long newChat(Long userId) {
        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        return jdbcTemplate.queryForObject(
                "insert into chats(user_id, chat_title, created_at, updated_at, is_deleted) "
                        + "values (?, 'idempotency chat', ?, ?, false) returning chat_id",
                Long.class, userId, now, now);
    }

    private int chatCount(Long userId) {
        return jdbcTemplate.queryForObject("select count(*) from chats where user_id = ?", Integer.class, userId);
    }

    private int userMessageCount(Long chatId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from messages where chat_id = ? and role = 'USER'", Integer.class, chatId);
    }

    private int aiJobCount(Long chatId) {
        return jdbcTemplate.queryForObject("select count(*) from ai_jobs where chat_id = ?", Integer.class, chatId);
    }
}
