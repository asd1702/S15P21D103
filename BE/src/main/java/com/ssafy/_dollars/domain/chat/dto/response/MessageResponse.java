package com.ssafy._dollars.domain.chat.dto.response;

import com.ssafy._dollars.domain.chat.entity.Message;
import com.ssafy._dollars.domain.chat.entity.MessageRole;

import java.time.LocalDateTime;

public record MessageResponse(
        Long messageId,
        Long chatId,
        MessageRole role,
        String content,
        LocalDateTime createdAt
) {

    public static MessageResponse from(Message message) {
        return new MessageResponse(
                message.getId(),
                message.getChatId(),
                message.getRole(),
                message.getContent(),
                message.getCreatedAt()
        );
    }
}
