package com.ssafy._dollars.domain.chat.ai.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.UUID;

import com.ssafy._dollars.domain.chat.entity.AiJob;
import com.ssafy._dollars.domain.chat.entity.AiJobStatus;
import com.ssafy._dollars.domain.chat.entity.Chat;
import com.ssafy._dollars.domain.chat.entity.Message;
import com.ssafy._dollars.domain.chat.entity.MessageRole;
import com.ssafy._dollars.domain.chat.repository.AiJobEventRepository;
import com.ssafy._dollars.domain.chat.repository.AiJobRepository;
import com.ssafy._dollars.domain.chat.repository.ChatRepository;
import com.ssafy._dollars.domain.chat.repository.MessageRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class AiChatEventProcessorIntegrationTest {

    private static final Long USER_ID = 1L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 18, 7, 0);

    @Autowired
    private AiChatEventProcessor processor;

    @Autowired
    private AiChatEventParser parser;

    @Autowired
    private ChatRepository chatRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private AiJobRepository aiJobRepository;

    @Autowired
    private AiJobEventRepository aiJobEventRepository;

    private Chat chat;
    private AiJob job;

    @BeforeEach
    void setUp() {
        chat = chatRepository.save(Chat.builder().userId(USER_ID).title("AI chat").build());
        Message userMessage = messageRepository.save(Message.builder()
                .chatId(chat.getId())
                .role(MessageRole.USER)
                .content("질문")
                .build());
        job = aiJobRepository.save(AiJob.requested(
                chat.getId(),
                userMessage.getId(),
                UUID.randomUUID(),
                NOW.plusMinutes(5),
                NOW
        ));
    }

    @AfterEach
    void tearDown() {
        aiJobEventRepository.deleteAll();
        aiJobRepository.deleteAll();
        messageRepository.deleteAll();
        chatRepository.deleteAll();
    }

    @Test
    void persistsStartedAndCompletedEffectsInTheSameDatabaseModel() {
        processor.process(event("AI_JOB_STARTED", "{}", UUID.randomUUID()));
        processor.process(event("AI_JOB_COMPLETED", "{\"finalAnswer\":\"최종 답변\"}", UUID.randomUUID()));

        AiJob reloaded = aiJobRepository.findById(job.getAiJobId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(AiJobStatus.COMPLETED);
        assertThat(reloaded.getAssistantMessageId()).isNotNull();
        assertThat(aiJobEventRepository.findAll()).hasSize(2);
        assertThat(messageRepository.findAll().stream()
                .filter(message -> message.getRole() == MessageRole.ASSISTANT))
                .hasSize(1);
    }

    @Test
    void exactDuplicateDoesNotCreateAnotherEventOrAssistantMessage() {
        UUID eventId = UUID.randomUUID();
        AiChatEventEnvelope event = event("AI_JOB_COMPLETED", "{\"finalAnswer\":\"최종 답변\"}", eventId);

        assertThat(processor.process(event)).isEqualTo(AiEventProcessingResult.APPLIED);
        assertThat(processor.process(event)).isEqualTo(AiEventProcessingResult.DUPLICATE);

        assertThat(aiJobEventRepository.findAll()).hasSize(1);
        assertThat(messageRepository.findAll().stream()
                .filter(message -> message.getRole() == MessageRole.ASSISTANT))
                .hasSize(1);
    }

    private AiChatEventEnvelope event(String type, String payload, UUID eventId) {
        return parser.parse(String.valueOf(chat.getId()), "{" +
                "\"eventId\":\"" + eventId + "\"," +
                "\"eventType\":\"" + type + "\"," +
                "\"eventVersion\":1," +
                "\"occurredAt\":\"2026-09-18T07:00:00Z\"," +
                "\"producer\":\"ai-agent\"," +
                "\"chatId\":" + chat.getId() + "," +
                "\"aiJobId\":" + job.getAiJobId() + "," +
                "\"executionId\":\"" + UUID.randomUUID() + "\"," +
                "\"sequenceNo\":1," +
                "\"payload\":" + payload +
                "}");
    }
}
