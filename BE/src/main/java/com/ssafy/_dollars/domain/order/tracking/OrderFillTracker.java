package com.ssafy._dollars.domain.order.tracking;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import com.ssafy._dollars.domain.order.service.OrderFillService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 접수된 주문의 체결 여부를 주기적으로 확인한다. 바뀌면 OrderFillService 가 화면에 알린다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderFillTracker {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Seoul");
    // 장전 동시호가부터 시간외 단일가가 끝날 때까지. 이 밖에서는 체결이 바뀌지 않는다.
    private static final LocalTime TRACKING_START = LocalTime.of(8, 0);
    private static final LocalTime TRACKING_END = LocalTime.of(18, 30);

    private final OrderFillClaimer claimer;
    private final OrderFillService orderFillService;
    private final OrderFillTrackingProperties properties;
    private final Clock clock;

    public void track() {
        if (!isTrackingTime(ZonedDateTime.now(clock.withZone(MARKET_ZONE)))) {
            return;
        }

        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<String> executionIds = claimer.claim(
                now,
                now.minus(properties.recheckInterval()),
                now.minus(properties.lookback()),
                properties.batchSize()
        );

        int failed = 0;
        for (String executionId : executionIds) {
            try {
                orderFillService.track(executionId);
            } catch (RuntimeException exception) {
                // 한 건이 실패해도 나머지는 계속 확인한다. 다음 주기에 다시 고른다.
                failed++;
                log.atWarn()
                        .addKeyValue("event", "order_fill_track_failed")
                        .addKeyValue("executionId", executionId)
                        .addKeyValue("reason", exception.getClass().getSimpleName())
                        .log("Order fill tracking failed for one execution");
            }
        }

        if (!executionIds.isEmpty()) {
            log.atInfo()
                    .addKeyValue("event", "order_fill_tracked")
                    .addKeyValue("checked", executionIds.size())
                    .addKeyValue("failed", failed)
                    .log("Order fills tracked");
        }
    }

    static boolean isTrackingTime(ZonedDateTime marketNow) {
        DayOfWeek day = marketNow.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            return false;
        }
        LocalTime time = marketNow.toLocalTime();
        return !time.isBefore(TRACKING_START) && time.isBefore(TRACKING_END);
    }
}
