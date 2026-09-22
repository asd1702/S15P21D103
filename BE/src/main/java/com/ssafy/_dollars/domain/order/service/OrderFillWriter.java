package com.ssafy._dollars.domain.order.service;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.entity.OrderExecutionStatus;
import com.ssafy._dollars.domain.order.entity.OrderFillStatus;
import com.ssafy._dollars.domain.order.repository.OrderExecutionRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;

import lombok.RequiredArgsConstructor;

/** 증권사 조회가 끝난 뒤 짧은 트랜잭션으로 체결 결과만 기록한다. */
@Service
@RequiredArgsConstructor
public class OrderFillWriter {

    private final OrderExecutionRepository orderExecutionRepository;

    public record Fill(OrderFillStatus status, int filledQty, Long avgFillPrice) {
    }

    @Transactional
    public OrderExecution record(String executionId, Optional<Fill> fill, LocalDateTime checkedAt) {
        OrderExecution execution = orderExecutionRepository.findByExecutionIdForUpdate(executionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        // 조회하는 사이 다른 요청이 먼저 끝냈다면 되돌리지 않는다.
        if (execution.getStatus() != OrderExecutionStatus.SUBMITTED
                || (execution.getFillStatus() != null && execution.getFillStatus().isFinal())) {
            return execution;
        }

        fill.ifPresentOrElse(
                result -> execution.recordFill(result.status(), result.filledQty(), result.avgFillPrice(), checkedAt),
                () -> execution.markFillChecked(checkedAt)
        );
        return execution;
    }
}
