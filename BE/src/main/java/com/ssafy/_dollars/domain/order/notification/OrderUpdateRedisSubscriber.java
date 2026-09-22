package com.ssafy._dollars.domain.order.notification;

import java.nio.charset.StandardCharsets;

import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import com.ssafy._dollars.domain.notification.service.SseEmitterRegistry;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderUpdateRedisSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final SseEmitterRegistry sseEmitterRegistry;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String raw = new String(message.getBody(), StandardCharsets.UTF_8);
            OrderUpdateMessage received = objectMapper.readValue(raw, OrderUpdateMessage.class);
            sseEmitterRegistry.send(received.userId(), OrderUpdateNotifier.SSE_EVENT, received.update());
        } catch (Exception exception) {
            log.atWarn()
                    .addKeyValue("event", "order_update_subscriber_failed")
                    .addKeyValue("reason", exception.getClass().getSimpleName())
                    .log("Malformed order update dropped");
        }
    }
}
