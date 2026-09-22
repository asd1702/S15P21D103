package com.ssafy._dollars.domain.order.tracking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "order.fill-tracking",
        name = "enabled",
        havingValue = "true"
)
public class OrderFillTrackingScheduler {

    private final OrderFillTracker tracker;

    @Scheduled(fixedDelayString = "${order.fill-tracking.fixed-delay-ms:5000}")
    public void track() {
        tracker.track();
    }
}
