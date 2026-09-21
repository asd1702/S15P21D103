package com.ssafy._dollars.domain.order.service;

import com.ssafy._dollars.domain.account.service.KisTokenRefreshService;
import com.ssafy._dollars.domain.account.coordination.UserKisOperationCoordinator;
import com.ssafy._dollars.domain.investment_bank.client.KisOrderClient;
import com.ssafy._dollars.domain.order.dto.response.OrderExecutionResponse;
import com.ssafy._dollars.domain.order.entity.OrderExecutionStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OrderExecutionServiceTest {

    private static final Long USER_ID = 42L;
    private static final String APPROVAL_ID = "approval-1";
    private static final String EXECUTION_ID = "execution-1";

    @Mock
    private OrderExecutionTransactionService transactionService;

    @Mock
    private KisTokenRefreshService tokenRefreshService;

    @Mock
    private KisOrderClient orderClient;

    @Mock
    private UserKisOperationCoordinator coordinator;

    private OrderExecutionService service;

    @BeforeEach
    void setUp() {
        service = new OrderExecutionService(transactionService, tokenRefreshService, orderClient, coordinator);
    }

    @Test
    void submitsOnceUsingReservedApprovalSnapshot() {
        KisOrderClient.KisOrderRequest template = template();
        given(transactionService.reserve(USER_ID, APPROVAL_ID))
                .willReturn(new OrderExecutionReservation(
                        response(OrderExecutionStatus.EXECUTING), true, EXECUTION_ID, template));
        given(tokenRefreshService.refresh(USER_ID)).willReturn("access-token");
        given(transactionService.isCurrentAccount(USER_ID, EXECUTION_ID)).willReturn(true);
        given(coordinator.execute(eq(USER_ID), any())).willAnswer(invocation ->
                Optional.of(invocation.<java.util.function.Supplier<KisOrderClient.KisOrderResult>>getArgument(1).get()));
        given(orderClient.placeOrder(any())).willReturn(KisOrderClient.KisOrderResult.submitted("broker-1"));
        given(transactionService.complete(eq(EXECUTION_ID), any()))
                .willReturn(response(OrderExecutionStatus.SUBMITTED));

        OrderExecutionResponse result = service.execute(USER_ID, APPROVAL_ID);

        assertThat(result.status()).isEqualTo(OrderExecutionStatus.SUBMITTED);
        verify(orderClient).placeOrder(any(KisOrderClient.KisOrderRequest.class));
        verify(transactionService).complete(eq(EXECUTION_ID), any(KisOrderClient.KisOrderResult.class));
    }

    @Test
    void existingExecutionIsIdempotentAndDoesNotCallKis() {
        given(transactionService.reserve(USER_ID, APPROVAL_ID))
                .willReturn(OrderExecutionReservation.existing(response(OrderExecutionStatus.SUBMITTED)));

        OrderExecutionResponse result = service.execute(USER_ID, APPROVAL_ID);

        assertThat(result.status()).isEqualTo(OrderExecutionStatus.SUBMITTED);
        verifyNoExternalCall();
    }

    @Test
    void inFlightExecutionIsReturnedWithoutASecondKisCall() {
        given(transactionService.reserve(USER_ID, APPROVAL_ID))
                .willReturn(OrderExecutionReservation.existing(response(OrderExecutionStatus.EXECUTING)));

        assertThat(service.execute(USER_ID, APPROVAL_ID).status())
                .isEqualTo(OrderExecutionStatus.EXECUTING);
        verifyNoExternalCall();
    }

    @Test
    void unknownExecutionIsTerminalForAutomaticRetry() {
        given(transactionService.reserve(USER_ID, APPROVAL_ID))
                .willReturn(OrderExecutionReservation.existing(response(OrderExecutionStatus.UNKNOWN)));

        assertThat(service.execute(USER_ID, APPROVAL_ID).status())
                .isEqualTo(OrderExecutionStatus.UNKNOWN);
        verifyNoExternalCall();
    }

    @Test
    void rejectedExecutionIsTerminalForAutomaticRetry() {
        given(transactionService.reserve(USER_ID, APPROVAL_ID))
                .willReturn(OrderExecutionReservation.existing(response(OrderExecutionStatus.REJECTED)));

        assertThat(service.execute(USER_ID, APPROVAL_ID).status())
                .isEqualTo(OrderExecutionStatus.REJECTED);
        verifyNoExternalCall();
    }

    @Test
    void ambiguousClientFailureIsRecordedAsUnknownAndNotRetried() {
        KisOrderClient.KisOrderRequest template = template();
        given(transactionService.reserve(USER_ID, APPROVAL_ID))
                .willReturn(new OrderExecutionReservation(
                        response(OrderExecutionStatus.EXECUTING), true, EXECUTION_ID, template));
        given(tokenRefreshService.refresh(USER_ID)).willReturn("access-token");
        given(transactionService.isCurrentAccount(USER_ID, EXECUTION_ID)).willReturn(true);
        given(coordinator.execute(eq(USER_ID), any())).willAnswer(invocation ->
                Optional.of(invocation.<java.util.function.Supplier<KisOrderClient.KisOrderResult>>getArgument(1).get()));
        given(orderClient.placeOrder(any())).willThrow(new RuntimeException("timeout"));
        given(transactionService.complete(eq(EXECUTION_ID), any()))
                .willReturn(response(OrderExecutionStatus.UNKNOWN));

        assertThat(service.execute(USER_ID, APPROVAL_ID).status())
                .isEqualTo(OrderExecutionStatus.UNKNOWN);
        verify(transactionService).complete(eq(EXECUTION_ID), any(KisOrderClient.KisOrderResult.class));
    }

    private void verifyNoExternalCall() {
        verifyNoInteractions(tokenRefreshService, orderClient);
        verify(transactionService, never()).complete(any(), any());
    }

    private KisOrderClient.KisOrderRequest template() {
        return new KisOrderClient.KisOrderRequest(
                "demo", null, "app-key", "secret-key", "01234567", "01",
                "005930", com.ssafy._dollars.domain.order.entity.OrderSide.BUY,
                1, com.ssafy._dollars.domain.order.entity.OrderType.LIMIT, 100L
        );
    }

    private OrderExecutionResponse response(OrderExecutionStatus status) {
        return new OrderExecutionResponse(APPROVAL_ID, EXECUTION_ID, status,
                status == OrderExecutionStatus.SUBMITTED ? "broker-1" : null, null);
    }
}
