package com.ssafy._dollars.domain.order.entity;

public enum OrderFillStatus {
    PENDING,
    PARTIAL,
    FILLED,
    // 체결되지 않은 수량이 남은 채 끝났다. 일부는 체결됐을 수 있다.
    CANCELED;

    public boolean isFinal() {
        return this == FILLED || this == CANCELED;
    }
}
