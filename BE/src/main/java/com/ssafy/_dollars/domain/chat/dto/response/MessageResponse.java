package com.ssafy._dollars.domain.chat.dto.response;

import com.ssafy._dollars.domain.chat.entity.Message;
import com.ssafy._dollars.domain.chat.entity.MessageRole;
import com.ssafy._dollars.domain.chat.service.UserMessageKeys;
import com.ssafy._dollars.domain.order.dto.response.OrderApprovalResponse;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * @param clientMessageId the id the client sent with a user message, so it can match its
 *                        pending message to the stored one; null for other messages
 */
public record MessageResponse(
        Long messageId,
        Long chatId,
        MessageRole role,
        String content,
        LocalDateTime createdAt,
        OrderApprovalResponse approval,
        UUID clientMessageId
) {

    public static MessageResponse from(Message message) {
        return of(message, null);
    }

    public static MessageResponse of(Message message, OrderApprovalResponse approval) {
        return new MessageResponse(
                message.getId(),
                message.getChatId(),
                message.getRole(),
                message.getContent(),
                message.getCreatedAt(),
                approval,
                UserMessageKeys.clientMessageId(message.getBusinessKey())
        );
    }

    public MessageResponse withApproval(OrderApprovalResponse approval) {
        return new MessageResponse(messageId, chatId, role, content, createdAt, approval, clientMessageId);
    }
}
