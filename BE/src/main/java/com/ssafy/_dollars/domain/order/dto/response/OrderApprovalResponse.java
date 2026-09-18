package com.ssafy._dollars.domain.order.dto.response;

import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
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
        String orderId
) {

    public static OrderApprovalResponse of(OrderApproval approval, LocalDateTime now) {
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
                approval.displayStatus(now),
                approval.getBrokerOrderId()
        );
    }
}
