package com.ssafy._dollars.domain.order.notification;

/** SSE {@code order.updated} 로 화면에 보내는 주문 카드 변경. FE 의 OrderUpdate 와 필드가 같다. */
public record OrderUpdateEvent(
        Long chatId,
        Long messageId,
        String approvalId,
        String status,
        String orderId,
        Integer filledQty,
        Long filledPrice,
        String reason
) {
}
