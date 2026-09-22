package com.ssafy._dollars.domain.order.entity;

import com.ssafy._dollars.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "order_executions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderExecution extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "order_execution_id")
    private Long id;

    @Column(name = "execution_id", nullable = false, unique = true, length = 36)
    private String executionId;

    @Column(name = "approval_id", nullable = false, unique = true, length = 64)
    private String approvalId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "account_id", nullable = false)
    private Integer accountId;

    @Column(name = "environment", nullable = false, length = 8)
    private String environment;

    @Column(name = "broker_code", nullable = false, length = 20)
    private String brokerCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private OrderExecutionStatus status;

    @Column(name = "external_order_id", length = 40)
    private String externalOrderId;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "fill_status", length = 16)
    private OrderFillStatus fillStatus;

    @Column(name = "filled_qty", nullable = false)
    private int filledQty;

    @Column(name = "avg_fill_price")
    private Long avgFillPrice;

    @Column(name = "fill_checked_at")
    private LocalDateTime fillCheckedAt;

    private OrderExecution(
            String executionId,
            String approvalId,
            Long userId,
            Integer accountId,
            String environment,
            String brokerCode,
            LocalDateTime requestedAt
    ) {
        this.executionId = executionId;
        this.approvalId = approvalId;
        this.userId = userId;
        this.accountId = accountId;
        this.environment = environment;
        this.brokerCode = brokerCode;
        this.requestedAt = requestedAt;
        this.status = OrderExecutionStatus.REQUESTED;
    }

    public static OrderExecution requested(
            String executionId,
            String approvalId,
            Long userId,
            Integer accountId,
            String environment,
            String brokerCode,
            LocalDateTime requestedAt
    ) {
        return new OrderExecution(
                executionId,
                approvalId,
                userId,
                accountId,
                environment,
                brokerCode,
                requestedAt
        );
    }

    public void markExecuting() {
        requireStatus(OrderExecutionStatus.REQUESTED);
        this.status = OrderExecutionStatus.EXECUTING;
    }

    public void markSubmitted(String externalOrderId, LocalDateTime submittedAt) {
        requireStatus(OrderExecutionStatus.EXECUTING);
        if (externalOrderId == null || externalOrderId.isBlank()) {
            throw new IllegalArgumentException("externalOrderId must not be blank");
        }
        this.externalOrderId = externalOrderId;
        this.failureCode = null;
        this.submittedAt = submittedAt;
        this.status = OrderExecutionStatus.SUBMITTED;
    }

    public void markRejected(String failureCode) {
        requireStatus(OrderExecutionStatus.EXECUTING);
        this.failureCode = normalizeFailureCode(failureCode);
        this.status = OrderExecutionStatus.REJECTED;
    }

    public void markUnknown(String failureCode) {
        requireStatus(OrderExecutionStatus.EXECUTING);
        this.failureCode = normalizeFailureCode(failureCode);
        this.status = OrderExecutionStatus.UNKNOWN;
    }

    public void recordFill(OrderFillStatus fillStatus, int filledQty, Long avgFillPrice, LocalDateTime checkedAt) {
        requireStatus(OrderExecutionStatus.SUBMITTED);
        this.fillStatus = fillStatus;
        this.filledQty = filledQty;
        this.avgFillPrice = avgFillPrice;
        this.fillCheckedAt = checkedAt;
    }

    public void markFillChecked(LocalDateTime checkedAt) {
        this.fillCheckedAt = checkedAt;
    }

    private void requireStatus(OrderExecutionStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("execution status must be " + expected);
        }
    }

    private static String normalizeFailureCode(String value) {
        if (value == null || value.isBlank()) {
            return "KIS_ORDER_UNKNOWN";
        }
        return value.length() <= 64 ? value : value.substring(0, 64);
    }
}
