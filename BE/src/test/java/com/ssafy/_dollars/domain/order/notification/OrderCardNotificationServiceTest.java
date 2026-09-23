package com.ssafy._dollars.domain.order.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ssafy._dollars.domain.order.entity.Order;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderStatus;
import com.ssafy._dollars.domain.order.entity.OrderType;
import com.ssafy._dollars.domain.order.entity.TradeEnvironment;
import com.ssafy._dollars.domain.order.reconciliation.OrderSnapshotInterpretation;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.domain.order.repository.OrderExecutionRepository;
import com.ssafy._dollars.domain.order.repository.OrderRepository;

@ExtendWith(MockitoExtension.class)
class OrderCardNotificationServiceTest {

    private static final Long ORDER_ID = 5L;
    private static final Long USER_ID = 1L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 21, 1, 0);
    private static final Instant NOW_INSTANT = NOW.toInstant(ZoneOffset.UTC);

    @Mock OrderRepository orderRepository;
    @Mock OrderApprovalRepository orderApprovalRepository;
    @Mock OrderExecutionRepository orderExecutionRepository;
    @Mock OrderUpdateNotifier notifier;

    private OrderCardNotificationService service() {
        return new OrderCardNotificationService(orderRepository, orderApprovalRepository,
                orderExecutionRepository, notifier, Clock.fixed(NOW_INSTANT, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("대사 결과를 카드가 보여 줄 모양 그대로 알림으로 보낸다")
    void sendsTheCardShapedUpdate() {
        Order order = filled();
        given(orderRepository.findById(ORDER_ID)).willReturn(Optional.of(order));
        given(orderApprovalRepository.findById(order.getOrderApprovalId())).willReturn(Optional.of(approved()));
        given(orderExecutionRepository.findById(order.getOrderExecutionId())).willReturn(Optional.empty());

        service().notifyOrderChanged(ORDER_ID);

        ArgumentCaptor<OrderUpdateEvent> event = ArgumentCaptor.forClass(OrderUpdateEvent.class);
        verify(notifier).publish(org.mockito.ArgumentMatchers.eq(USER_ID), event.capture());
        assertThat(event.getValue().chatId()).isEqualTo(10L);
        assertThat(event.getValue().messageId()).isEqualTo(100L);
        assertThat(event.getValue().approvalId()).isEqualTo("ord_x");
        assertThat(event.getValue().status()).isEqualTo("FILLED");
        assertThat(event.getValue().orderId()).isEqualTo("0016300100");
        assertThat(event.getValue().filledQty()).isEqualTo(3);
        assertThat(event.getValue().filledPrice()).isEqualTo(70000L);
    }

    @Test
    @DisplayName("알릴 주문이나 승인안이 없으면 조용히 넘어간다")
    void skipsWhenNothingToShow() {
        given(orderRepository.findById(ORDER_ID)).willReturn(Optional.empty());

        service().notifyOrderChanged(ORDER_ID);

        verifyNoInteractions(notifier);
    }

    @Test
    @DisplayName("알림이 실패해도 대사는 계속되도록 예외를 삼킨다")
    void swallowsFailures() {
        willThrow(new IllegalStateException("db down")).given(orderRepository).findById(ORDER_ID);

        assertThatCode(() -> service().notifyOrderChanged(ORDER_ID)).doesNotThrowAnyException();
    }

    private static OrderApproval approved() {
        OrderApproval approval = OrderApproval.builder()
                .approvalId("ord_x")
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
                .expiresAt(NOW.plusMinutes(5))
                .build();
        approval.approve();
        return approval;
    }

    private static Order filled() {
        Order order = Order.submitting(3L, 2L, USER_ID, 7, "demo", "KIS", "005930", "삼성전자",
                OrderSide.BUY, OrderType.LIMIT, 3L, 70000L, NOW_INSTANT);
        order.markSubmitted("0016300100", NOW_INSTANT);
        order.applyReconciliation(new OrderSnapshotInterpretation(
                OrderStatus.FILLED, 3L, 210000L, BigDecimal.valueOf(70000), 0L,
                null, null, null), NOW_INSTANT);
        return order;
    }
}
