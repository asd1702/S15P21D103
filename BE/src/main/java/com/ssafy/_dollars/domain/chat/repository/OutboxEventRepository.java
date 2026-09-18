package com.ssafy._dollars.domain.chat.repository;

import com.ssafy._dollars.domain.chat.entity.OutboxEvent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {
}
