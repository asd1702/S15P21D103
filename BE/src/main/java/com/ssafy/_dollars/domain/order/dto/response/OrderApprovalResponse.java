package com.ssafy._dollars.domain.order.dto.response;

import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderType;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record OrderApprovalResponse(
        String approvalId,
        String env,
        String symbol,
        String name,
        OrderSide side,
        Integer qty,
        OrderType orderType,
        Long price,
        Long estimatedAmount,
        boolean isEstimate,
        Long referencePrice,
        Long worstCaseAmount,
        boolean isFullSell,
        Long profitLoss,
        BigDecimal profitLossRate,
        List<String> warnings,
        LocalDateTime expiresAt,
        ApprovalStatus status,
        String orderId,
        Integer filledQty,
        Long filledPrice,
        String failureCode
) {

    public static OrderApprovalResponse of(OrderApproval approval, LocalDateTime now) {
        return of(approval, now, null);
    }

    /** 승인안에 주문 실행·체결 결과를 얹어 카드가 보여 줄 상태를 만든다. */
    public static OrderApprovalResponse of(OrderApproval approval, LocalDateTime now, OrderExecution execution) {
        return new OrderApprovalResponse(
                approval.getApprovalId(),
                approval.getEnvironment().toApiValue(),
                approval.getSymbol(),
                approval.getStockName(),
                approval.getSide(),
                approval.getQuantity(),
                approval.getOrderType(),
                approval.getPrice(),
                approval.getEstimatedAmount(),
                approval.isEstimate(),
                approval.getReferencePrice(),
                approval.getWorstCaseAmount(),
                approval.isFullSell(),
                approval.getProfitLoss(),
                approval.getProfitLossRate(),
                approval.getWarnings(),
                approval.getExpiresAt(),
                cardStatus(approval.displayStatus(now), execution),
                execution != null && execution.getExternalOrderId() != null
                        ? execution.getExternalOrderId()
                        : approval.getBrokerOrderId(),
                execution == null ? null : execution.getFilledQty(),
                execution == null ? null : execution.getAvgFillPrice(),
                execution == null ? null : execution.getFailureCode()
        );
    }

    private static ApprovalStatus cardStatus(ApprovalStatus approvalStatus, OrderExecution execution) {
        if (approvalStatus != ApprovalStatus.APPROVED || execution == null) {
            return approvalStatus;
        }
        return switch (execution.getStatus()) {
            case REQUESTED, EXECUTING -> ApprovalStatus.SUBMITTED;
            case REJECTED -> ApprovalStatus.REJECTED;
            case UNKNOWN -> ApprovalStatus.UNKNOWN;
            case SUBMITTED -> {
                if (execution.getFillStatus() == null) {
                    yield ApprovalStatus.SUBMITTED;
                }
                yield switch (execution.getFillStatus()) {
                    case PENDING -> ApprovalStatus.SUBMITTED;
                    case PARTIAL -> ApprovalStatus.PARTIALLY_FILLED;
                    case FILLED -> ApprovalStatus.FILLED;
                    case CANCELED -> ApprovalStatus.CANCELED;
                };
            }
        };
    }
}
