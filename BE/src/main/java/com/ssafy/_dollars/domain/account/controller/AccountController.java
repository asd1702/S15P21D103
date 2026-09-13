package com.ssafy._dollars.domain.account.controller;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ssafy._dollars.domain.account.dto.request.AccountConnectRequest;
import com.ssafy._dollars.domain.account.dto.response.AccountConnectResponse;
import com.ssafy._dollars.domain.account.service.AccountConnectionCommand;
import com.ssafy._dollars.domain.account.service.AccountConnectionRequestMapper;
import com.ssafy._dollars.domain.account.service.AccountConnectionResult;
import com.ssafy._dollars.domain.account.service.AccountConnectionService;
import com.ssafy._dollars.domain.account.service.AccountDisconnectService;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ApiResponse;
import com.ssafy._dollars.global.response.ErrorCode;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountConnectionService accountConnectionService;
    private final AccountDisconnectService accountDisconnectService;
    private final AccountConnectionRequestMapper requestMapper;

    @PostMapping
    public ResponseEntity<ApiResponse<AccountConnectResponse>> connect(
            Authentication authentication,
            @Valid @RequestBody AccountConnectRequest request
    ) {
        Long userId = authenticatedUserId(authentication);
        AccountConnectionCommand command = requestMapper.toCommand(userId, request);
        AccountConnectionResult result = accountConnectionService.connect(command);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(AccountConnectResponse.from(result)));
    }

    @DeleteMapping
    public ResponseEntity<Void> disconnect(Authentication authentication) {
        Long userId = authenticatedUserId(authentication);
        accountDisconnectService.disconnect(userId);
        return ResponseEntity.noContent().build();
    }

    private static Long authenticatedUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Long userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }
}
