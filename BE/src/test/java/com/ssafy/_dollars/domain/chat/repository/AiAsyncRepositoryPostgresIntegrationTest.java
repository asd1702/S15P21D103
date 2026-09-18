package com.ssafy._dollars.domain.chat.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ssafy._dollars.domain.chat.constant.AiEventProducers;
import com.ssafy._dollars.domain.chat.constant.AiEventTypes;
import com.ssafy._dollars.domain.chat.constant.AiKafkaTopics;
import com.ssafy._dollars.domain.chat.constant.AiJobTerminalCodes;
import com.ssafy._dollars.domain.chat.entity.AiJob;
import com.ssafy._dollars.domain.chat.entity.AiJobEvent;
import com.ssafy._dollars.domain.chat.entity.AiJobStatus;
import com.ssafy._dollars.domain.chat.entity.OutboxEvent;
import com.ssafy._dollars.domain.chat.entity.OutboxEventStatus;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("postgres-smoke")
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
class AiAsyncRepositoryPostgresIntegrationTest {

    private static final LocalDateTime NOW = LocalDateTime.now().withNano(0);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AiJobRepository aiJobRepository;

    @Autowired
    private AiJobEventRepository aiJobEventRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    private Long userId;
    private Long chatId;
    private Long userMessageId;
    private final List<UUID> outboxEventIds = new ArrayList<>();

    @BeforeEach
    void setUpFixture() {
        String providerUserId = "ai-job-test-" + UUID.randomUUID();
        jdbcTemplate.queryForObject(
                "insert into users(provider, provider_user_id, user_name, role, created_at, updated_at) "
                        + "values ('GOOGLE', ?, 'AI test user', 'USER', ?, ?) returning user_id",
                Long.class,
                providerUserId,
                NOW,
                NOW
        );
        userId = jdbcTemplate.queryForObject(
                "select user_id from users where provider_user_id = ?",
                Long.class,
                providerUserId
        );
        chatId = jdbcTemplate.queryForObject(
                "insert into chats(user_id, chat_title, created_at, updated_at, is_deleted) "
                        + "values (?, 'AI test chat', ?, ?, false) returning chat_id",
                Long.class,
                userId,
                NOW,
                NOW
        );
        userMessageId = insertMessage("USER", "hello");
    }

    @AfterEach
    void cleanUpFixture() {
        outboxEventIds.forEach(eventId ->
                jdbcTemplate.update("delete from outbox_events where event_id = ?", eventId));
        if (userId != null) {
            jdbcTemplate.update("delete from users where user_id = ?", userId);
        }
        outboxEventIds.clear();
    }

    @Test
    void enforcesOneActiveJobPerChatAndAllowsJobAfterTerminalState() {
        AiJob first = saveRequested(userMessageId, UUID.randomUUID());
        AiJob second = AiJob.requested(chatId, insertMessage("USER", "second"), UUID.randomUUID(), NOW.plusMinutes(5), NOW);

        assertThatThrownBy(() -> aiJobRepository.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class);

        first.fail(AiJobTerminalCodes.AI_JOB_TIMEOUT, NOW.plusMinutes(1));
        aiJobRepository.saveAndFlush(first);

        AiJob afterTerminal = AiJob.requested(
                chatId,
                insertMessage("USER", "third"),
                UUID.randomUUID(),
                NOW.plusMinutes(5),
                NOW
        );
        AiJob saved = aiJobRepository.saveAndFlush(afterTerminal);

        assertThat(aiJobRepository.findActiveByChatId(chatId))
                .get()
                .extracting(AiJob::getAiJobId)
                .isEqualTo(saved.getAiJobId());
    }

    @Test
    void roundTripsNullableEventMetadataAndJsonPayload() {
        AiJob job = saveRequested(userMessageId, UUID.randomUUID());
        UUID eventId = UUID.randomUUID();
        AiJobEvent event = AiJobEvent.builder()
                .eventId(eventId)
                .aiJobId(job.getAiJobId())
                .eventType(AiEventTypes.AI_JOB_TIMED_OUT)
                .eventVersion((short) 1)
                .producer(AiEventProducers.BACKEND)
                .payload(JsonNodeFactory.instance.objectNode()
                        .put("terminalCode", AiJobTerminalCodes.AI_JOB_TIMEOUT))
                .occurredAt(NOW)
                .recordedAt(NOW)
                .build();

        AiJobEvent saved = aiJobEventRepository.saveAndFlush(event);
        AiJobEvent reloaded = aiJobEventRepository.findById(saved.getAiJobEventId()).orElseThrow();

        assertThat(reloaded.getExecutionId()).isNull();
        assertThat(reloaded.getSequenceNo()).isNull();
        assertThat(reloaded.getPayload().get("terminalCode").asText())
                .isEqualTo(AiJobTerminalCodes.AI_JOB_TIMEOUT);
        assertThat(aiJobEventRepository.existsByEventId(eventId)).isTrue();

        AiJobEvent duplicate = AiJobEvent.builder()
                .eventId(eventId)
                .aiJobId(job.getAiJobId())
                .eventType(AiEventTypes.AI_JOB_TIMED_OUT)
                .eventVersion((short) 1)
                .producer(AiEventProducers.BACKEND)
                .payload(JsonNodeFactory.instance.objectNode())
                .occurredAt(NOW)
                .recordedAt(NOW)
                .build();
        assertThatThrownBy(() -> aiJobEventRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void persistsOutboxStateTransitionsAndJsonEnvelope() {
        UUID eventId = UUID.randomUUID();
        outboxEventIds.add(eventId);
        ObjectNode eventBody = JsonNodeFactory.instance.objectNode()
                .put("eventId", eventId.toString())
                .put("eventType", AiEventTypes.AI_RESPONSE_REQUESTED)
                .put("eventVersion", 1)
                .put("producer", AiEventProducers.BACKEND)
                .put("chatId", chatId)
                .put("aiJobId", 1L);
        OutboxEvent outbox = OutboxEvent.builder()
                .eventId(eventId)
                .aggregateType("AI_JOB")
                .aggregateId(1L)
                .topic(AiKafkaTopics.REQUEST)
                .messageKey("1")
                .eventType(AiEventTypes.AI_RESPONSE_REQUESTED)
                .eventVersion((short) 1)
                .eventBody(eventBody)
                .availableAt(NOW)
                .build();

        OutboxEvent saved = outboxEventRepository.saveAndFlush(outbox);
        saved.claim("worker-1", NOW.plusMinutes(1));
        saved.releaseForRetry(NOW.plusMinutes(2), "PUBLISH_TIMEOUT");
        saved.claim("worker-2", NOW.plusMinutes(3));
        saved.markPublished(NOW.plusMinutes(4));
        outboxEventRepository.saveAndFlush(saved);

        OutboxEvent reloaded = outboxEventRepository.findById(saved.getOutboxId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(reloaded.getAttemptCount()).isEqualTo(2);
        assertThat(reloaded.getEventBody().get("chatId").asLong()).isEqualTo(chatId);
    }

    private AiJob saveRequested(Long messageId, UUID requestEventId) {
        return aiJobRepository.saveAndFlush(
                AiJob.requested(chatId, messageId, requestEventId, NOW.plusMinutes(5), NOW)
        );
    }

    private Long insertMessage(String role, String content) {
        return jdbcTemplate.queryForObject(
                "insert into messages(chat_id, role, content, created_at, updated_at, is_deleted) "
                        + "values (?, ?, ?, ?, ?, false) returning message_id",
                Long.class,
                chatId,
                role,
                content,
                NOW,
                NOW
        );
    }
}
