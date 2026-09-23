package com.ssafy._dollars.domain.notification.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import com.ssafy._dollars.domain.order.service.OrderNotificationPublisherProperties;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

@Slf4j
@Component
public class OrderNotificationRedisSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final SseEmitterRegistry sseEmitterRegistry;
    private final OrderNotificationPublisherProperties properties;

    public OrderNotificationRedisSubscriber(
            ObjectMapper objectMapper,
            SseEmitterRegistry sseEmitterRegistry,
            OrderNotificationPublisherProperties properties
    ) {
        this.objectMapper = objectMapper;
        this.sseEmitterRegistry = sseEmitterRegistry;
        this.properties = properties;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String raw = new String(message.getBody(), StandardCharsets.UTF_8);
            OrderNotificationPayload notification = objectMapper.readValue(raw, OrderNotificationPayload.class);
            boolean delivered = sseEmitterRegistry.send(
                    notification.userId(),
                    properties.sseEventName(),
                    notification.eventId().toString(),
                    notification
            );
            log.atDebug()
                    .addKeyValue("event", delivered
                            ? "order_notification_sse_sent"
                            : "order_notification_sse_skipped_no_connection")
                    .addKeyValue("eventId", notification.eventId())
                    .addKeyValue("orderId", notification.orderId())
                    .addKeyValue("userId", notification.userId())
                    .addKeyValue("stateVersion", notification.stateVersion())
                    .log(delivered
                            ? "Order notification delivered to local SSE"
                            : "No local SSE connection for order notification");
        } catch (Exception exception) {
            log.atWarn()
                    .addKeyValue("event", "order_notification_subscriber_failed")
                    .addKeyValue("exceptionType", exception.getClass().getSimpleName())
                    .log("Malformed order notification dropped");
        }
    }
}
