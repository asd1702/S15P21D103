package com.ssafy._dollars.domain.chat.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * @param clientMessageId optional id the client generates once per send action and
 *                        reuses on every retry, so a retried request stores one message
 */
public record MessageCreate(
        @NotBlank(message = "메시지는 필수입니다.")
        @Size(max = MessageCreate.CONTENT_MAX_LENGTH, message = "메시지는 4000자를 넘을 수 없습니다.")
        String content,

        UUID clientMessageId
) {

    public static final int CONTENT_MAX_LENGTH = 4000;
}
