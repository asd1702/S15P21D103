package com.ssafy._dollars.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ssafy._dollars.domain.account.coordination.UserKisOperationCoordinator;
import com.ssafy._dollars.domain.investment_bank.client.KisDailyOrder;
import com.ssafy._dollars.domain.order.dto.response.OrderApprovalResponse;
import com.ssafy._dollars.domain.order.notification.OrderUpdateEvent;
import com.ssafy._dollars.domain.order.notification.OrderUpdateNotifier;
import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.entity.OrderFillStatus;
import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderType;
import com.ssafy._dollars.domain.order.entity.TradeEnvironment;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.domain.order.repository.OrderExecutionRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;

@ExtendWith(MockitoExtension.class)
class OrderFillServiceTest {

    private static final Long USER_ID = 42L;
    private static final String APPROVAL_ID = "ord_fill";
    private static final String ORDER_NUMBER = "0016300100";
    // 한국 시간 2026-09-21 08:30. UTC 날짜(9/20)와 한국 날짜가 다른 시각으로 둔다.
    private static final Instant NOW = Instant.parse("2026-09-20T23:30:00Z");
    private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

    @Mock OrderApprovalRepository orderApprovalRepository;
    @Mock OrderExecutionRepository orderExecutionRepository;
    @Mock OrderHistoryService orderHistoryService;
    @Mock UserKisOperationCoordinator coordinator;
    @Mock OrderFillWriter writer;
    @Mock OrderUpdateNotifier notifier;

    private OrderFillService service;

    @BeforeEach
    void setUp() {
        service = new OrderFillService(orderApprovalRepository, orderExecutionRepository, orderHistoryService,
                coordinator, writer, notifier, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("전부 체결되면 체결 완료로 본다")
    void fullyFilledIsFilled() {
        OrderFillWriter.Fill fill = OrderFillService.fillOf(row(3, 3, 0, false, 70000), today(), today());

        assertThat(fill).isEqualTo(new OrderFillWriter.Fill(OrderFillStatus.FILLED, 3, 70000L));
    }

    @Test
    @DisplayName("당일에는 미체결·부분체결을 그대로 두고, 날이 지나면 끝난 주문으로 정리한다")
    void unfinishedOrdersCloseAfterTheDay() {
        LocalDate today = today();
        LocalDate yesterday = today.minusDays(1);

        assertThat(OrderFillService.fillOf(row(3, 0, 3, false, 0), today, today).status())
                .isEqualTo(OrderFillStatus.PENDING);
        assertThat(OrderFillService.fillOf(row(3, 1, 2, false, 70000), today, today).status())
                .isEqualTo(OrderFillStatus.PARTIAL);
        assertThat(OrderFillService.fillOf(row(3, 0, 3, false, 0), yesterday, today).status())
                .isEqualTo(OrderFillStatus.CANCELED);
        assertThat(OrderFillService.fillOf(row(3, 1, 2, false, 70000), yesterday, today))
                .isEqualTo(new OrderFillWriter.Fill(OrderFillStatus.CANCELED, 1, 70000L));
    }

    @Test
    @DisplayName("취소된 주문은 체결된 수량을 남긴 채 취소로 본다")
    void canceledKeepsFilledQuantity() {
        assertThat(OrderFillService.fillOf(row(3, 1, 0, true, 70000), today(), today()))
                .isEqualTo(new OrderFillWriter.Fill(OrderFillStatus.CANCELED, 1, 70000L));
    }

    @Test
    @DisplayName("체결 전에는 평균 체결가가 없다")
    void noAveragePriceBeforeFill() {
        assertThat(OrderFillService.fillOf(row(3, 0, 3, false, 0), today(), today()).avgFillPrice()).isNull();
    }

    @Test
    @DisplayName("접수된 주문만, 끝나지 않았고 5초가 지났을 때만 다시 묻는다")
    void checksOnlyOpenSubmittedOrdersNotTooOften() {
        assertThat(OrderFillService.needsCheck(null, NOW_UTC)).isFalse();
        assertThat(OrderFillService.needsCheck(unknownExecution(), NOW_UTC)).isFalse();
        assertThat(OrderFillService.needsCheck(submittedExecution(), NOW_UTC)).isTrue();

        OrderExecution recentlyChecked = submittedExecution();
        recentlyChecked.recordFill(OrderFillStatus.PENDING, 0, null, NOW_UTC.minusSeconds(4));
        assertThat(OrderFillService.needsCheck(recentlyChecked, NOW_UTC)).isFalse();

        OrderExecution checkedBefore = submittedExecution();
        checkedBefore.recordFill(OrderFillStatus.PARTIAL, 1, 70000L, NOW_UTC.minusSeconds(5));
        assertThat(OrderFillService.needsCheck(checkedBefore, NOW_UTC)).isTrue();

        OrderExecution filled = submittedExecution();
        filled.recordFill(OrderFillStatus.FILLED, 3, 70000L, NOW_UTC.minusMinutes(10));
        assertThat(OrderFillService.needsCheck(filled, NOW_UTC)).isFalse();
    }

    @Test
    @DisplayName("주문한 한국 날짜와 주문번호로 증권사에 묻고 결과를 카드 상태로 돌려준다")
    void asksBrokerWithKoreanOrderDate() {
        OrderExecution execution = submittedExecution();
        givenApprovalAndExecution(execution);
        givenCoordinatorRuns();
        given(orderHistoryService.findOrder(USER_ID, 7, LocalDate.of(2026, 9, 21), ORDER_NUMBER))
                .willReturn(Optional.of(row(3, 3, 0, false, 70000)));
        given(writer.record(eq(execution.getExecutionId()), any(), eq(NOW_UTC))).willAnswer(invocation -> {
            Optional<OrderFillWriter.Fill> fill = invocation.getArgument(1);
            fill.ifPresent(f -> execution.recordFill(f.status(), f.filledQty(), f.avgFillPrice(), NOW_UTC));
            return execution;
        });

        OrderApprovalResponse response = service.refresh(USER_ID, APPROVAL_ID);

        assertThat(response.status()).isEqualTo(ApprovalStatus.FILLED);
        assertThat(response.orderId()).isEqualTo(ORDER_NUMBER);
        assertThat(response.filledQty()).isEqualTo(3);
        assertThat(response.filledPrice()).isEqualTo(70000L);
        verify(notifier).publish(USER_ID, new OrderUpdateEvent(
                10L, 100L, APPROVAL_ID, "FILLED", ORDER_NUMBER, 3, 70000L, null));
    }

    @Test
    @DisplayName("증권사에서 주문을 못 찾으면 확인 시각만 남긴다")
    void recordsCheckTimeWhenBrokerHasNoRow() {
        OrderExecution execution = submittedExecution();
        givenApprovalAndExecution(execution);
        givenCoordinatorRuns();
        given(orderHistoryService.findOrder(any(), any(), any(), any())).willReturn(Optional.empty());
        given(writer.record(any(), any(), any())).willReturn(execution);

        service.refresh(USER_ID, APPROVAL_ID);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Optional<OrderFillWriter.Fill>> fill = ArgumentCaptor.forClass(Optional.class);
        verify(writer).record(eq(execution.getExecutionId()), fill.capture(), eq(NOW_UTC));
        assertThat(fill.getValue()).isEmpty();
    }

    @Test
    @DisplayName("다른 증권사 작업이 진행 중이면 저장된 상태를 그대로 돌려준다")
    void returnsStoredStateWhenLockIsBusy() {
        OrderExecution execution = submittedExecution();
        givenApprovalAndExecution(execution);
        given(coordinator.execute(eq(USER_ID), any())).willReturn(Optional.empty());

        OrderApprovalResponse response = service.refresh(USER_ID, APPROVAL_ID);

        assertThat(response.status()).isEqualTo(ApprovalStatus.SUBMITTED);
        verifyNoInteractions(orderHistoryService, writer);
    }

    @Test
    @DisplayName("체결이 끝난 주문은 증권사를 부르지 않는다")
    void finishedOrderDoesNotCallBroker() {
        OrderExecution execution = submittedExecution();
        execution.recordFill(OrderFillStatus.FILLED, 3, 70000L, NOW_UTC.minusHours(1));
        givenApprovalAndExecution(execution);

        assertThat(service.refresh(USER_ID, APPROVAL_ID).status()).isEqualTo(ApprovalStatus.FILLED);
        verifyNoInteractions(coordinator, orderHistoryService, writer);
    }

    @Test
    @DisplayName("주문을 보내지 않은 승인안은 승인안 상태 그대로 돌려준다")
    void approvalWithoutExecution() {
        given(orderApprovalRepository.findByApprovalId(APPROVAL_ID)).willReturn(Optional.of(approval()));
        given(orderExecutionRepository.findByApprovalId(APPROVAL_ID)).willReturn(Optional.empty());

        assertThat(service.refresh(USER_ID, APPROVAL_ID).status()).isEqualTo(ApprovalStatus.READY);
        verifyNoInteractions(coordinator);
    }

    @Test
    @DisplayName("다른 사용자의 승인안은 없는 것으로 본다")
    void foreignApprovalIsNotFound() {
        given(orderApprovalRepository.findByApprovalId(APPROVAL_ID)).willReturn(Optional.of(approval()));

        assertThatThrownBy(() -> service.refresh(99L, APPROVAL_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        verify(orderExecutionRepository, never()).findByApprovalId(any());
    }

    @Test
    @DisplayName("체결 결과가 그대로면 화면에 알리지 않는다")
    void noNotificationWhenNothingChanged() {
        OrderExecution execution = submittedExecution();
        givenApprovalAndExecution(execution);
        givenCoordinatorRuns();
        given(orderHistoryService.findOrder(any(), any(), any(), any())).willReturn(Optional.empty());
        given(writer.record(any(), any(), any())).willReturn(execution);

        service.refresh(USER_ID, APPROVAL_ID);

        verifyNoInteractions(notifier);
    }

    @Test
    @DisplayName("자동 추적은 확인 간격과 상관없이 열린 주문을 확인한다")
    void trackChecksOpenExecutionEvenIfJustClaimed() {
        OrderExecution execution = submittedExecution();
        execution.recordFill(OrderFillStatus.PENDING, 0, null, NOW_UTC);
        OrderApproval approval = approval();
        approval.approve();
        given(orderExecutionRepository.findByExecutionId("exec-1")).willReturn(Optional.of(execution));
        given(orderApprovalRepository.findByApprovalId(APPROVAL_ID)).willReturn(Optional.of(approval));
        givenCoordinatorRuns();
        given(orderHistoryService.findOrder(USER_ID, 7, LocalDate.of(2026, 9, 21), ORDER_NUMBER))
                .willReturn(Optional.of(row(3, 1, 2, false, 70000)));
        given(writer.record(eq("exec-1"), any(), eq(NOW_UTC))).willAnswer(invocation -> {
            Optional<OrderFillWriter.Fill> fill = invocation.getArgument(1);
            fill.ifPresent(f -> execution.recordFill(f.status(), f.filledQty(), f.avgFillPrice(), NOW_UTC));
            return execution;
        });

        service.track("exec-1");

        verify(notifier).publish(eq(USER_ID), any());
        assertThat(execution.getFillStatus()).isEqualTo(OrderFillStatus.PARTIAL);
    }

    @Test
    @DisplayName("자동 추적은 끝난 주문을 건너뛴다")
    void trackSkipsFinishedExecution() {
        OrderExecution execution = submittedExecution();
        execution.recordFill(OrderFillStatus.FILLED, 3, 70000L, NOW_UTC.minusMinutes(1));
        given(orderExecutionRepository.findByExecutionId("exec-1")).willReturn(Optional.of(execution));

        service.track("exec-1");

        verifyNoInteractions(coordinator, orderHistoryService, writer, notifier);
    }

    private void givenApprovalAndExecution(OrderExecution execution) {
        OrderApproval approval = approval();
        approval.approve();
        given(orderApprovalRepository.findByApprovalId(APPROVAL_ID)).willReturn(Optional.of(approval));
        given(orderExecutionRepository.findByApprovalId(APPROVAL_ID)).willReturn(Optional.of(execution));
    }

    private void givenCoordinatorRuns() {
        given(coordinator.execute(eq(USER_ID), any())).willAnswer(invocation -> {
            Supplier<?> operation = invocation.getArgument(1);
            return Optional.of(operation.get());
        });
    }

    private static LocalDate today() {
        return LocalDate.of(2026, 9, 21);
    }

    private static OrderApproval approval() {
        return OrderApproval.builder()
                .approvalId(APPROVAL_ID)
                .userId(USER_ID)
                .chatId(10L)
                .messageId(100L)
                .environment(TradeEnvironment.DEMO)
                .symbol("005930")
                .stockName("삼성전자")
                .side(OrderSide.BUY)
                .quantity(3)
                .orderType(OrderType.LIMIT)
                .price(70000L)
                .estimatedAmount(210000L)
                .estimate(false)
                .referencePrice(70000L)
                .warnings(List.of())
                .expiresAt(NOW_UTC.plusMinutes(5))
                .build();
    }

    // 승인 시각은 UTC 로 저장된다. 이 값은 한국 날짜로 9월 21일이다.
    private static OrderExecution submittedExecution() {
        OrderExecution execution = OrderExecution.requested(
                "exec-1", APPROVAL_ID, USER_ID, 7, "demo", "KIS", NOW_UTC.minusMinutes(1));
        execution.markExecuting();
        execution.markSubmitted(ORDER_NUMBER, NOW_UTC.minusMinutes(1));
        return execution;
    }

    private static OrderExecution unknownExecution() {
        OrderExecution execution = OrderExecution.requested(
                "exec-2", APPROVAL_ID, USER_ID, 7, "demo", "KIS", NOW_UTC.minusMinutes(1));
        execution.markExecuting();
        execution.markUnknown("KIS_ORDER_AMBIGUOUS");
        return execution;
    }

    private static KisDailyOrder row(long orderQty, long filledQty, long remainQty, boolean canceled, long avg) {
        return new KisDailyOrder(ORDER_NUMBER, "", "005930", "삼성전자", "02", "00",
                orderQty, filledQty, remainQty, 0, canceled, 70000, avg, avg * filledQty, "20260921", "083000");
    }
}
