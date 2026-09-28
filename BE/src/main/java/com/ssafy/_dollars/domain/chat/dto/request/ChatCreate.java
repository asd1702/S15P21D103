package com.ssafy._dollars.domain.chat.dto.request;

import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

/**
 * @param clientRequestId optional id the client generates once per create action and
 *                        reuses on every retry, so a retried request returns the same chat
 */
public record ChatCreate(
        @NotBlank(message = "메시지는 필수입니다.")
        String message,

        UUID clientRequestId
) {}
