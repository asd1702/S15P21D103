package com.ssafy._dollars.domain.order.notification;

/** Redis 로 서버 사이에 오가는 메시지. 받는 서버가 userId 로 그 사용자의 SSE 연결을 찾는다. */
public record OrderUpdateMessage(
        Long userId,
        OrderUpdateEvent update
) {
}
