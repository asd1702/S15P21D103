package com.ssafy._dollars.domain.investment_bank.client;

import java.time.LocalDateTime;


public record IbToken(
        String accessToken,
        LocalDateTime expiresAt
) {}
