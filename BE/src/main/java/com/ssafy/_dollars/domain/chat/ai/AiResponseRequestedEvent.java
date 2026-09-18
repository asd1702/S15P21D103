package com.ssafy._dollars.domain.chat.ai;

import java.time.Instant;
import java.util.UUID;

public record AiResponseRequestedEvent(
        UUID eventId,
        String eventType,
        int eventVersion,
        Instant occurredAt,
        String producer,
        Long chatId,
        Long aiJobId,
        Payload payload
) {

    public record Payload(
            Long userId,
            Long userMessageId,
            Instant deadlineAt,
            AiContextSnapshot context
    ) {
    }
}
