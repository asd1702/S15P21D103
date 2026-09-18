package com.ssafy._dollars.domain.chat.repository;

import java.util.Collection;
import java.util.Optional;

import com.ssafy._dollars.domain.chat.entity.AiJob;
import com.ssafy._dollars.domain.chat.entity.AiJobStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;

@Repository
public interface AiJobRepository extends JpaRepository<AiJob, Long> {

    @Query("select j from AiJob j "
            + "where j.chatId = :chatId "
            + "and j.status in (com.ssafy._dollars.domain.chat.entity.AiJobStatus.REQUESTED, "
            + "com.ssafy._dollars.domain.chat.entity.AiJobStatus.PROCESSING)")
    Optional<AiJob> findActiveByChatId(@Param("chatId") Long chatId);

    Optional<AiJob> findByChatIdAndStatusIn(
            Long chatId,
            Collection<AiJobStatus> statuses
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AiJob j where j.aiJobId = :aiJobId")
    Optional<AiJob> findByIdForUpdate(@Param("aiJobId") Long aiJobId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AiJob j "
            + "where j.chatId = :chatId "
            + "and j.status in (com.ssafy._dollars.domain.chat.entity.AiJobStatus.REQUESTED, "
            + "com.ssafy._dollars.domain.chat.entity.AiJobStatus.PROCESSING)")
    Optional<AiJob> findActiveByChatIdForUpdate(@Param("chatId") Long chatId);
}
