package com.ssafy._dollars.domain.account.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class LocalTokenRefreshSingleFlightTest {

    @Test
    void sameUserSharesOneInFlightAction() throws Exception {
        LocalTokenRefreshSingleFlight singleFlight = new LocalTokenRefreshSingleFlight();
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        try {
            List<Future<String>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> singleFlight.execute(42L, () -> {
                calls.incrementAndGet();
                started.countDown();
                await(release);
                return "same-token";
            })));
            assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
            for (int i = 1; i < 20; i++) {
                futures.add(pool.submit(() -> singleFlight.execute(42L, () -> {
                    calls.incrementAndGet();
                    return "unexpected";
                })));
            }
            release.countDown();
            for (Future<String> future : futures) {
                assertThat(future.get(1, TimeUnit.SECONDS)).isEqualTo("same-token");
            }
            assertThat(calls).hasValue(1);
            assertThat(singleFlight.inFlightCount()).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void differentUsersDoNotShareFlight() throws Exception {
        LocalTokenRefreshSingleFlight singleFlight = new LocalTokenRefreshSingleFlight();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<String> first = pool.submit(() -> singleFlight.execute(100L, () -> {
                entered.countDown();
                await(release);
                return "one";
            }));
            Future<String> second = pool.submit(() -> singleFlight.execute(200L, () -> {
                entered.countDown();
                await(release);
                return "two";
            }));
            assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            assertThat(first.get(1, TimeUnit.SECONDS)).isEqualTo("one");
            assertThat(second.get(1, TimeUnit.SECONDS)).isEqualTo("two");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void failedFlightIsRemovedAndCanBeRetried() throws Exception {
        LocalTokenRefreshSingleFlight singleFlight = new LocalTokenRefreshSingleFlight();
        assertThatThrownBy(() -> singleFlight.execute(42L, () -> {
            throw new IllegalStateException("failed");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(singleFlight.inFlightCount()).isZero();
        assertThat(singleFlight.execute(42L, () -> "recovered")).isEqualTo("recovered");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(1, TimeUnit.SECONDS)) {
                throw new AssertionError("test synchronization timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("test thread interrupted", exception);
        }
    }
}
