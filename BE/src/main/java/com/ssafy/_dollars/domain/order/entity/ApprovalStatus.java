package com.ssafy._dollars.domain.order.entity;

public enum ApprovalStatus {
    READY,
    APPROVED,
    EXPIRED,
    SUPERSEDED,
    SUBMITTED,
    PARTIALLY_FILLED,
    FILLED,
    REJECTED,
    CANCELED,
    // 사용자가 주문을 보내기 전에 거절했다. CANCELED 는 이미 나간 주문이 취소된 경우다.
    DECLINED
}
