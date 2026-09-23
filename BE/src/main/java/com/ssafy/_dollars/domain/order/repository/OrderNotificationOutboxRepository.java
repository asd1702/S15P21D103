package com.ssafy._dollars.domain.order.repository;

import com.ssafy._dollars.domain.order.entity.OrderNotificationOutbox;
import com.ssafy._dollars.domain.order.entity.OrderNotificationOutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderNotificationOutboxRepository extends JpaRepository<OrderNotificationOutbox, Long> {

    Optional<OrderNotificationOutbox> findByEventId(UUID eventId);

    List<OrderNotificationOutbox> findTop100ByStatusOrderByNextAttemptAtAscIdAsc(
            OrderNotificationOutboxStatus status
    );
}
