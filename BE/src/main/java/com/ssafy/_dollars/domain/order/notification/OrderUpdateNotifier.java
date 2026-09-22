package com.ssafy._dollars.domain.order.notification;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.ssafy._dollars.domain.chat.notification.AiNotificationProperties;
import com.ssafy._dollars.domain.notification.service.SseEmitterRegistry;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

/**
 * 주문 카드 변경을 사용자 화면으로 보낸다.
 *
 * <p>SSE 연결은 여러 서버 중 한 곳에만 붙어 있다. Redis 알림이 켜져 있으면 모든 서버에
 * 뿌리고, 연결을 가진 서버가 보낸다. 꺼져 있으면(로컬·단일 서버) 이 서버에서 바로 보낸다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderUpdateNotifier {

    public static final String CHANNEL = "order.notifications";
    public static final String SSE_EVENT = "order.updated";

    private final AiNotificationProperties notificationProperties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final SseEmitterRegistry sseEmitterRegistry;

    public void publish(Long userId, OrderUpdateEvent update) {
        try {
            if (!notificationProperties.enabled()) {
                sseEmitterRegistry.send(userId, SSE_EVENT, update);
                return;
            }
            String payload = objectMapper.writeValueAsString(new OrderUpdateMessage(userId, update));
            redisTemplate.convertAndSend(CHANNEL, payload);
        } catch (RuntimeException exception) {
            // 알림은 놓쳐도 된다. 대화를 열면 카드가 다시 확인한다.
            log.atWarn()
                    .addKeyValue("event", "order_update_publish_failed")
                    .addKeyValue("approvalId", update.approvalId())
                    .addKeyValue("reason", exception.getClass().getSimpleName())
                    .log("Order update notification failed");
        }
    }
}
