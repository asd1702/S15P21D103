package com.ssafy._dollars.domain.order.service;

import com.ssafy._dollars.domain.order.entity.OrderNotificationOutbox;
import com.ssafy._dollars.domain.order.entity.OrderNotificationOutboxStatus;
import com.ssafy._dollars.domain.order.repository.OrderNotificationOutboxRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class OrderNotificationOutboxClaimService {

    private final OrderNotificationOutboxRepository repository;
    private final OrderNotificationPublisherProperties properties;
    private final Clock clock;

    public OrderNotificationOutboxClaimService(
            OrderNotificationOutboxRepository repository,
            OrderNotificationPublisherProperties properties,
            Clock clock
    ) {
        this.repository = repository;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<ClaimedOrderNotification> claim() {
        Instant now = clock.instant();
        Instant lockedUntil = now.plus(properties.leaseDuration());
        return repository.findClaimableForUpdate(now, properties.batchSize()).stream()
                .map(outbox -> claimOne(outbox, now, lockedUntil))
                .toList();
    }

    private ClaimedOrderNotification claimOne(OrderNotificationOutbox outbox, Instant now, Instant lockedUntil) {
        boolean recovered = outbox.getStatus() == OrderNotificationOutboxStatus.PUBLISHING;
        if (recovered) {
            outbox.recoverExpired(now);
            log.atInfo()
                    .addKeyValue("event", "order_notification_recovered")
                    .addKeyValue("eventId", outbox.getEventId())
                    .addKeyValue("orderId", outbox.getOrderId())
                    .log("Expired order notification lease recovered");
        }
        UUID token = UUID.randomUUID();
        outbox.claim(token, properties.instanceId(), lockedUntil, now);
        log.atDebug()
                .addKeyValue("event", "order_notification_claimed")
                .addKeyValue("eventId", outbox.getEventId())
                .addKeyValue("orderId", outbox.getOrderId())
                .addKeyValue("attemptCount", outbox.getAttemptCount())
                .addKeyValue("podId", properties.instanceId())
                .log("Order notification outbox claimed");
        return ClaimedOrderNotification.from(outbox);
    }
}
