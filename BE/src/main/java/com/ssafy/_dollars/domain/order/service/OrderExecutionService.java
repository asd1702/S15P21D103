package com.ssafy._dollars.domain.order.service;

import com.ssafy._dollars.domain.account.service.KisTokenRefreshService;
import com.ssafy._dollars.domain.account.coordination.UserKisCoordinationException;
import com.ssafy._dollars.domain.account.coordination.UserKisOperationCoordinator;
import com.ssafy._dollars.domain.investment_bank.client.KisOrderClient;
import com.ssafy._dollars.domain.order.dto.response.OrderExecutionResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Coordinates reserve -> external call -> completion without holding a DB transaction over HTTP. */
@Service
@Slf4j
public class OrderExecutionService {

    private final OrderExecutionTransactionService transactionService;
    private final KisTokenRefreshService tokenRefreshService;
    private final KisOrderClient orderClient;
    private final UserKisOperationCoordinator coordinator;

    public OrderExecutionService(
            OrderExecutionTransactionService transactionService,
            KisTokenRefreshService tokenRefreshService,
            KisOrderClient orderClient,
            UserKisOperationCoordinator coordinator
    ) {
        this.transactionService = transactionService;
        this.tokenRefreshService = tokenRefreshService;
        this.orderClient = orderClient;
        this.coordinator = coordinator;
    }

    public OrderExecutionResponse execute(Long userId, String approvalId) {
        OrderExecutionReservation reservation = transactionService.reserve(userId, approvalId);
        if (!reservation.callRequired()) {
            return reservation.response();
        }

        String accessToken;
        try {
            accessToken = tokenRefreshService.refresh(userId);
        } catch (RuntimeException exception) {
            log.atWarn()
                    .addKeyValue("event", "order_execution_precondition_failed")
                    .addKeyValue("executionId", reservation.executionId())
                    .addKeyValue("approvalId", approvalId)
                    .addKeyValue("reason", "TOKEN_ACQUISITION_FAILED")
                    .addKeyValue("exception_type", exception.getClass().getSimpleName())
                    .log("Token acquisition failed before order endpoint");
            return transactionService.complete(
                    reservation.executionId(),
                    KisOrderClient.KisOrderResult.rejected("TOKEN_ACQUISITION_FAILED")
            );
        }

        KisOrderClient.KisOrderRequest template = reservation.requestTemplate();
        KisOrderClient.KisOrderRequest request = new KisOrderClient.KisOrderRequest(
                template.tradingEnvironment(),
                accessToken,
                template.appKey(),
                template.secretKey(),
                template.accountNumber(),
                template.accountProductCode(),
                template.symbol(),
                template.side(),
                template.quantity(),
                template.orderType(),
                template.price()
        );

        KisOrderClient.KisOrderResult result;
        try {
            result = coordinator.execute(userId, () -> {
                if (!transactionService.isCurrentAccount(userId, reservation.executionId())) {
                    return KisOrderClient.KisOrderResult.rejected("ACCOUNT_NOT_AVAILABLE");
                }
                return orderClient.placeOrder(request);
            }).orElseGet(() -> KisOrderClient.KisOrderResult.rejected("ORDER_COORDINATION_UNAVAILABLE"));
        } catch (UserKisCoordinationException exception) {
            log.atWarn()
                    .addKeyValue("event", "order_execution_precondition_failed")
                    .addKeyValue("executionId", reservation.executionId())
                    .addKeyValue("approvalId", approvalId)
                    .addKeyValue("reason", "ORDER_COORDINATION_UNAVAILABLE")
                    .log("User KIS coordination failed before order endpoint");
            result = KisOrderClient.KisOrderResult.rejected("ORDER_COORDINATION_UNAVAILABLE");
        } catch (RuntimeException exception) {
            log.atWarn()
                    .addKeyValue("event", "order_execution_ambiguous")
                    .addKeyValue("executionId", reservation.executionId())
                    .addKeyValue("approvalId", approvalId)
                    .addKeyValue("exception_type", exception.getClass().getSimpleName())
                    .log("Order execution result is unknown after external call boundary");
            result = KisOrderClient.KisOrderResult.unknown("KIS_ORDER_AMBIGUOUS");
        }
        return transactionService.complete(reservation.executionId(), result);
    }
}
