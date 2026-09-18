package com.ssafy._dollars.domain.notification.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@Slf4j
@Component
public class SseEmitterRegistry {

    private static final Duration EMITTER_TIMEOUT = Duration.ofMinutes(30);

    private static final String CONNECTED_EVENT = "connected";
    private static final String HEARTBEAT_COMMENT = "heartbeat";

    private final Map<Long, SseEmitter> emitters = new ConcurrentHashMap<>();
    private final Supplier<SseEmitter> emitterFactory;

    public SseEmitterRegistry() {
        this(() -> new SseEmitter(EMITTER_TIMEOUT.toMillis()));
    }

    SseEmitterRegistry(Supplier<SseEmitter> emitterFactory) {
        this.emitterFactory = emitterFactory;
    }

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = emitterFactory.get();

        SseEmitter previous = emitters.put(userId, emitter);
        if (previous != null) {
            previous.complete();
        }

        emitter.onCompletion(() -> emitters.remove(userId, emitter));
        emitter.onTimeout(() -> emitters.remove(userId, emitter));
        emitter.onError(e -> emitters.remove(userId, emitter));

        send(userId, CONNECTED_EVENT, Map.of("userId", userId));
        return emitter;
    }

    public boolean send(Long userId, String eventName, Object data) {
        return send(userId, eventName, null, data);
    }

    public boolean send(Long userId, String eventName, String eventId, Object data) {
        SseEmitter emitter = emitters.get(userId);
        if (emitter == null) {
            return false;
        }

        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event()
                    .name(eventName)
                    .data(data);
            if (eventId != null) {
                builder.id(eventId);
            }
            emitter.send(builder);
        } catch (IOException | IllegalStateException e) {
            log.debug("SSE 전송 실패로 연결을 정리합니다. userId={}, event={}", userId, eventName);
            emitter.completeWithError(e);
            return false;
        }
        return true;
    }

    public void disconnect(Long userId) {
        SseEmitter emitter = emitters.remove(userId);
        if (emitter != null) {
            emitter.complete();
        }
    }

    public int activeCount() {
        return emitters.size();
    }

    @Scheduled(fixedRateString = "${sse.heartbeat-interval:20s}")
    void heartbeat() {
        emitters.forEach((userId, emitter) -> {
            try {
                emitter.send(SseEmitter.event().comment(HEARTBEAT_COMMENT));
            } catch (IOException | IllegalStateException e) {
                emitter.completeWithError(e);
            }
        });
    }

}
