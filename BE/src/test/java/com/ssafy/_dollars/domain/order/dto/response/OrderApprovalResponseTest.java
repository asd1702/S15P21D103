package com.ssafy._dollars.domain.order.dto.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.entity.OrderFillStatus;
import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderType;
import com.ssafy._dollars.domain.order.entity.TradeEnvironment;

class OrderApprovalResponseTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 21, 1, 0);

    @Test
    @DisplayName("주문을 보내기 전 상태는 실행 기록과 상관없이 그대로 보인다")
    void preOrderStatusesStayAsIs() {
        OrderApproval declined = approval();
        declined.decline();

        assertThat(OrderApprovalResponse.of(approval(), NOW, null).status()).isEqualTo(ApprovalStatus.READY);
        assertThat(OrderApprovalResponse.of(declined, NOW, null).status()).isEqualTo(ApprovalStatus.DECLINED);
        assertThat(OrderApprovalResponse.of(approved(), NOW, null).status()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    @DisplayName("주문을 보낸 뒤에는 실행·체결 결과로 카드 상태를 정한다")
    void executionDecidesCardStatus() {
        assertThat(status(executing())).isEqualTo(ApprovalStatus.SUBMITTED);
        assertThat(status(submitted())).isEqualTo(ApprovalStatus.SUBMITTED);
        assertThat(status(filled(OrderFillStatus.PENDING, 0))).isEqualTo(ApprovalStatus.SUBMITTED);
        assertThat(status(filled(OrderFillStatus.PARTIAL, 1))).isEqualTo(ApprovalStatus.PARTIALLY_FILLED);
        assertThat(status(filled(OrderFillStatus.FILLED, 3))).isEqualTo(ApprovalStatus.FILLED);
        assertThat(status(filled(OrderFillStatus.CANCELED, 1))).isEqualTo(ApprovalStatus.CANCELED);

        OrderExecution rejected = executing();
        rejected.markRejected("APBK0919");
        assertThat(status(rejected)).isEqualTo(ApprovalStatus.REJECTED);

        OrderExecution unknown = executing();
        unknown.markUnknown("KIS_ORDER_AMBIGUOUS");
        assertThat(status(unknown)).isEqualTo(ApprovalStatus.UNKNOWN);
    }

    @Test
    @DisplayName("주문번호·체결 수량·평균가·실패 코드를 함께 준다")
    void carriesExecutionDetails() {
        OrderApprovalResponse response = OrderApprovalResponse.of(approved(), NOW, filled(OrderFillStatus.PARTIAL, 1));

        assertThat(response.orderId()).isEqualTo("0016300100");
        assertThat(response.filledQty()).isEqualTo(1);
        assertThat(response.filledPrice()).isEqualTo(70000L);

        OrderExecution rejected = executing();
        rejected.markRejected("APBK0919");
        assertThat(OrderApprovalResponse.of(approved(), NOW, rejected).failureCode()).isEqualTo("APBK0919");
    }

    private static ApprovalStatus status(OrderExecution execution) {
        return OrderApprovalResponse.of(approved(), NOW, execution).status();
    }

    private static OrderApproval approved() {
        OrderApproval approval = approval();
        approval.approve();
        return approval;
    }

    private static OrderExecution executing() {
        OrderExecution execution = OrderExecution.requested("exec-1", "ord_x", 1L, 7, "demo", "KIS", NOW);
        execution.markExecuting();
        return execution;
    }

    private static OrderExecution submitted() {
        OrderExecution execution = executing();
        execution.markSubmitted("0016300100", NOW);
        return execution;
    }

    private static OrderExecution filled(OrderFillStatus status, int qty) {
        OrderExecution execution = submitted();
        execution.recordFill(status, qty, qty > 0 ? 70000L : null, NOW);
        return execution;
    }

    private static OrderApproval approval() {
        return OrderApproval.builder()
                .approvalId("ord_x")
                .userId(1L)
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
    }
}
