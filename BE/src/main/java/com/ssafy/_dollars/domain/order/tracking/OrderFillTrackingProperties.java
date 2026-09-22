package com.ssafy._dollars.domain.order.tracking;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "order.fill-tracking")
public record OrderFillTrackingProperties(
        boolean enabled,
        long fixedDelayMs,
        int batchSize,
        // 같은 주문을 다시 확인하기까지 기다리는 시간. 증권사 호출 제한을 지키기 위해서다.
        Duration recheckInterval,
        // 이보다 오래전에 접수된 주문은 추적하지 않는다.
        Duration lookback
) {
    public OrderFillTrackingProperties {
        if (fixedDelayMs <= 0) {
            throw new IllegalArgumentException("fill tracking fixedDelayMs must be positive");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("fill tracking batchSize must be positive");
        }
        if (recheckInterval == null || recheckInterval.isNegative() || recheckInterval.isZero()) {
            throw new IllegalArgumentException("fill tracking recheckInterval must be positive");
        }
        if (lookback == null || lookback.isNegative() || lookback.isZero()) {
            throw new IllegalArgumentException("fill tracking lookback must be positive");
        }
    }
}
