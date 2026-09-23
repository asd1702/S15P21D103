package com.ssafy._dollars.domain.order.controller;

import com.ssafy._dollars.domain.order.dto.request.OrderApprovalRequest;
import com.ssafy._dollars.domain.order.dto.response.OrderExecutionResponse;
import com.ssafy._dollars.domain.order.dto.response.OrderSnapshotResponse;
import com.ssafy._dollars.domain.order.service.OrderApprovalService;
import com.ssafy._dollars.domain.order.service.OrderExecutionService;
import com.ssafy._dollars.domain.order.service.OrderSnapshotService;
import com.ssafy._dollars.global.response.ApiResponse;
import com.ssafy._dollars.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping(value = "/api/v1/orders", produces = MediaType.APPLICATION_JSON_VALUE)
public class OrderController {

    private final OrderApprovalService orderApprovalService;
    private final OrderExecutionService orderExecutionService;
    private final OrderSnapshotService orderSnapshotService;

    @PostMapping
    public ResponseEntity<ApiResponse<OrderExecutionResponse>> approve(
            Authentication authentication,
            @Valid @RequestBody OrderApprovalRequest request
    ) {
        Long userId = AuthenticatedUser.id(authentication);
        orderApprovalService.approve(userId, request.approvalId());
        return ResponseEntity.ok(ApiResponse.ok(
                orderExecutionService.execute(userId, request.approvalId())
        ));
    }

    @GetMapping("/{approvalId}/status")
    public ResponseEntity<ApiResponse<OrderSnapshotResponse>> status(
            Authentication authentication,
            @PathVariable String approvalId
    ) {
        Long userId = AuthenticatedUser.id(authentication);
        return ResponseEntity.ok(ApiResponse.ok(orderSnapshotService.getByApprovalId(userId, approvalId)));
    }
}
