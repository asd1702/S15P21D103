package com.ssafy._dollars.domain.chat.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.LocalDateTime;
import java.util.UUID;

import com.ssafy._dollars.domain.chat.constant.AiJobTerminalCodes;

import org.junit.jupiter.api.Test;

class AiJobTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 18, 12, 0);

    @Test
    void allowsTheSupportedLifecycleTransitions() {
        AiJob job = AiJob.requested(10L, 20L, UUID.randomUUID(), NOW.plusMinutes(5), NOW);

        job.markProcessing(NOW.plusSeconds(1));
        assertThat(job.getStatus()).isEqualTo(AiJobStatus.PROCESSING);

        job.complete(30L, NOW.plusSeconds(2));
        assertThat(job.getStatus()).isEqualTo(AiJobStatus.COMPLETED);
        assertThat(job.getAssistantMessageId()).isEqualTo(30L);
        assertThat(job.getTerminalCode()).isNull();
    }

    @Test
    void rejectsTransitionsFromTerminalState() {
        AiJob job = AiJob.requested(10L, 20L, UUID.randomUUID(), NOW.plusMinutes(5), NOW);
        job.fail(AiJobTerminalCodes.AI_JOB_TIMEOUT, NOW.plusMinutes(1));

        assertThatIllegalStateException()
                .isThrownBy(() -> job.markProcessing(NOW.plusMinutes(2)));
        assertThatIllegalStateException()
                .isThrownBy(() -> job.cancel(AiJobTerminalCodes.USER_CANCELLED, NOW.plusMinutes(2)));
    }

    @Test
    void requiresTerminalFieldsForFailure() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AiJob.builder()
                        .chatId(10L)
                        .userMessageId(20L)
                        .requestEventId(UUID.randomUUID())
                        .status(AiJobStatus.FAILED)
                        .deadlineAt(NOW.plusMinutes(5))
                        .lastActivityAt(NOW)
                        .build());
    }
}
