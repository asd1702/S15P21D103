package com.ssafy._dollars.domain.chat.repository;

import java.time.LocalDateTime;
import java.util.List;

import com.ssafy._dollars.domain.chat.entity.OutboxEvent;
import com.ssafy._dollars.domain.chat.entity.OutboxEventStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    List<OutboxEvent> findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAscOutboxIdAsc(
            OutboxEventStatus status,
            LocalDateTime availableAt
    );
}
