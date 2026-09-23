package com.ssafy._dollars.domain.order.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.ssafy._dollars.domain.chat.notification.AiNotificationProperties;
import com.ssafy._dollars.domain.notification.service.SseEmitterRegistry;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class OrderUpdateNotifierTest {

    private static final Long USER_ID = 42L;
    private static final OrderUpdateEvent UPDATE =
            new OrderUpdateEvent(10L, 100L, "ord_x", "FILLED", "0016300100", 3, 70000L, null);

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final SseEmitterRegistry registry = mock(SseEmitterRegistry.class);

    @Test
    @DisplayName("Redis 알림이 꺼져 있으면 이 서버의 SSE 로 바로 보낸다")
    void sendsLocallyWithoutRedis() {
        notifier(false).publish(USER_ID, UPDATE);

        verify(registry).send(USER_ID, "order.updated", UPDATE);
        verifyNoInteractions(redisTemplate);
    }

    @Test
    @DisplayName("Redis 알림이 켜져 있으면 모든 서버가 받도록 Redis 로 보내고, 받은 서버가 SSE 로 전달한다")
    void publishesThroughRedisAndSubscriberDelivers() {
        notifier(true).publish(USER_ID, UPDATE);

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).convertAndSend(eq(OrderUpdateNotifier.CHANNEL), payload.capture());
        verifyNoInteractions(registry);

        Message message = mock(Message.class);
        given(message.getBody()).willReturn(payload.getValue().getBytes(StandardCharsets.UTF_8));
        new OrderUpdateRedisSubscriber(objectMapper, registry).onMessage(message, null);

        verify(registry).send(USER_ID, "order.updated", UPDATE);
    }

    @Test
    @DisplayName("알림 전송이 실패해도 예외를 밖으로 던지지 않는다")
    void swallowsPublishFailure() {
        given(redisTemplate.convertAndSend(anyString(), anyString())).willThrow(new IllegalStateException("down"));

        notifier(true).publish(USER_ID, UPDATE);
    }

    @Test
    @DisplayName("깨진 메시지는 버린다")
    void dropsMalformedMessage() {
        Message message = mock(Message.class);
        given(message.getBody()).willReturn("{broken".getBytes(StandardCharsets.UTF_8));

        new OrderUpdateRedisSubscriber(objectMapper, registry).onMessage(message, null);

        verify(registry, org.mockito.Mockito.never()).send(any(), anyString(), any());
    }

    private OrderUpdateNotifier notifier(boolean redisEnabled) {
        return new OrderUpdateNotifier(
                new AiNotificationProperties(redisEnabled, "ai.chat.notifications", "ai-chat-event"),
                redisTemplate, objectMapper, registry);
    }
}
