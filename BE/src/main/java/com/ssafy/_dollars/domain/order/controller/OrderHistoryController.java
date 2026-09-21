package com.ssafy._dollars.domain.order.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ssafy._dollars.domain.order.dto.request.OrderHistoryFilter;
import com.ssafy._dollars.domain.order.dto.response.OrderHistoryResponse;
import com.ssafy._dollars.domain.order.service.OrderHistoryService;
import com.ssafy._dollars.global.response.ApiResponse;
import com.ssafy._dollars.global.security.AuthenticatedUser;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/orders")
public class OrderHistoryController {

    private final OrderHistoryService orderHistoryService;

    @GetMapping
    public ResponseEntity<ApiResponse<OrderHistoryResponse>> getHistory(
            Authentication authentication,
            @RequestParam(defaultValue = "1") int days,
            @RequestParam(defaultValue = "ALL") String status
    ) {
        Long userId = AuthenticatedUser.id(authentication);
        OrderHistoryFilter filter = OrderHistoryFilter.from(status);
        return ResponseEntity.ok(ApiResponse.ok(orderHistoryService.getHistory(userId, days, filter)));
    }
}
