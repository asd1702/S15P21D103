package com.ssafy._dollars.domain.chat.ai;

public record AiContextMessage(
        Long messageId,
        String role,
        String content
) {
}
