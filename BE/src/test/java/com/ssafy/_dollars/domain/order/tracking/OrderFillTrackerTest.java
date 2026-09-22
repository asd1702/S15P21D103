package com.ssafy._dollars.domain.order.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ssafy._dollars.domain.order.service.OrderFillService;

@ExtendWith(MockitoExtension.class)
class OrderFillTrackerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final OrderFillTrackingProperties PROPERTIES =
            new OrderFillTrackingProperties(true, 5000, 20, Duration.ofSeconds(10), Duration.ofDays(3));

    @Mock OrderFillClaimer claimer;
    @Mock OrderFillService orderFillService;

    @Test
    @DisplayName("평일 08:00~18:30(한국 시간)에만 추적한다")
    void tracksOnlyDuringMarketHours() {
        assertThat(OrderFillTracker.isTrackingTime(seoul(2026, 9, 21, 8, 0))).isTrue();
        assertThat(OrderFillTracker.isTrackingTime(seoul(2026, 9, 21, 7, 59))).isFalse();
        assertThat(OrderFillTracker.isTrackingTime(seoul(2026, 9, 21, 18, 29))).isTrue();
        assertThat(OrderFillTracker.isTrackingTime(seoul(2026, 9, 21, 18, 30))).isFalse();
        assertThat(OrderFillTracker.isTrackingTime(seoul(2026, 9, 19, 10, 0))).isFalse();
        assertThat(OrderFillTracker.isTrackingTime(seoul(2026, 9, 20, 10, 0))).isFalse();
    }

    @Test
    @DisplayName("재확인 간격과 추적 기간으로 주문을 고르고, 한 건이 실패해도 나머지를 확인한다")
    void claimsWithWindowsAndContinuesAfterFailure() {
        // 한국 시간 2026-09-21(월) 10:00
        Instant now = Instant.parse("2026-09-21T01:00:00Z");
        LocalDateTime nowUtc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        OrderFillTracker tracker = new OrderFillTracker(claimer, orderFillService, PROPERTIES,
                Clock.fixed(now, ZoneOffset.UTC));
        given(claimer.claim(nowUtc, nowUtc.minusSeconds(10), nowUtc.minusDays(3), 20))
                .willReturn(List.of("exec-1", "exec-2"));
        willThrow(new IllegalStateException("boom")).given(orderFillService).track("exec-1");

        tracker.track();

        verify(orderFillService).track("exec-1");
        verify(orderFillService).track("exec-2");
    }

    @Test
    @DisplayName("장 시간 밖에서는 주문을 고르지도 않는다")
    void doesNothingOutsideMarketHours() {
        // 한국 시간 2026-09-21(월) 20:00
        OrderFillTracker tracker = new OrderFillTracker(claimer, orderFillService, PROPERTIES,
                Clock.fixed(Instant.parse("2026-09-21T11:00:00Z"), ZoneOffset.UTC));

        tracker.track();

        verifyNoInteractions(claimer, orderFillService);
    }

    @Test
    @DisplayName("고를 주문이 없으면 확인하지 않는다")
    void nothingToCheck() {
        OrderFillTracker tracker = new OrderFillTracker(claimer, orderFillService, PROPERTIES,
                Clock.fixed(Instant.parse("2026-09-21T01:00:00Z"), ZoneOffset.UTC));
        given(claimer.claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), anyInt())).willReturn(List.of());

        tracker.track();

        verifyNoInteractions(orderFillService);
    }

    private static ZonedDateTime seoul(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SEOUL);
    }
}
