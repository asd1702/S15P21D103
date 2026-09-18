package com.ssafy._dollars.domain.chat.ai;

import java.util.List;

public record AiContextSnapshot(
        String summary,
        List<AiContextMessage> recentMessages,
        AiContextMessage currentMessage
) {
    public AiContextSnapshot {
        recentMessages = List.copyOf(recentMessages);
    }
}
