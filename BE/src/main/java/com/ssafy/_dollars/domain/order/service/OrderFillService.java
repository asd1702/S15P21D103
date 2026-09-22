package com.ssafy._dollars.domain.order.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.ssafy._dollars.domain.account.coordination.UserKisCoordinationException;
import com.ssafy._dollars.domain.account.coordination.UserKisOperationCoordinator;
import com.ssafy._dollars.domain.investment_bank.client.KisDailyOrder;
import com.ssafy._dollars.domain.order.notification.OrderUpdateEvent;
import com.ssafy._dollars.domain.order.notification.OrderUpdateNotifier;
import com.ssafy._dollars.domain.order.dto.response.OrderApprovalResponse;
import com.ssafy._dollars.domain.order.dto.response.OrderHistoryStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.entity.OrderExecutionStatus;
import com.ssafy._dollars.domain.order.entity.OrderFillStatus;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.domain.order.repository.OrderExecutionRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;

import lombok.extern.slf4j.Slf4j;

/** 접수된 주문이 얼마나 체결됐는지 증권사에 물어 카드 상태를 갱신한다. */
@Slf4j
@Service
public class OrderFillService {

    // 같은 주문을 이보다 자주 물으면 저장된 값을 돌려준다. 증권사 호출 제한을 지키기 위해서다.
    static final Duration RECHECK_INTERVAL = Duration.ofSeconds(5);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Seoul");

    private final OrderApprovalRepository orderApprovalRepository;
    private final OrderExecutionRepository orderExecutionRepository;
    private final OrderHistoryService orderHistoryService;
    private final UserKisOperationCoordinator coordinator;
    private final OrderFillWriter writer;
    private final OrderUpdateNotifier notifier;
    private final Clock clock;

    public OrderFillService(
            OrderApprovalRepository orderApprovalRepository,
            OrderExecutionRepository orderExecutionRepository,
            OrderHistoryService orderHistoryService,
            UserKisOperationCoordinator coordinator,
            OrderFillWriter writer,
            OrderUpdateNotifier notifier,
            Clock clock
    ) {
        this.orderApprovalRepository = orderApprovalRepository;
        this.orderExecutionRepository = orderExecutionRepository;
        this.orderHistoryService = orderHistoryService;
        this.coordinator = coordinator;
        this.writer = writer;
        this.notifier = notifier;
        this.clock = clock;
    }

    public OrderApprovalResponse refresh(Long userId, String approvalId) {
        OrderApproval approval = orderApprovalRepository.findByApprovalId(approvalId)
                .filter(found -> found.getUserId().equals(userId))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        OrderExecution execution = orderExecutionRepository.findByApprovalId(approvalId).orElse(null);
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

        if (!needsCheck(execution, now)) {
            return OrderApprovalResponse.of(approval, now, execution);
        }
        return OrderApprovalResponse.of(approval, now, check(approval, execution, now));
    }

    /** 자동 추적용. 이미 이번 차례로 골라 둔 주문이라 확인 간격은 따지지 않는다. */
    public void track(String executionId) {
        OrderExecution execution = orderExecutionRepository.findByExecutionId(executionId).orElse(null);
        if (!isOpen(execution)) {
            return;
        }
        orderApprovalRepository.findByApprovalId(execution.getApprovalId())
                .ifPresent(approval -> check(approval, execution,
                        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
    }

    private OrderExecution check(OrderApproval approval, OrderExecution execution, LocalDateTime now) {
        Fill before = Fill.of(execution);
        LocalDate orderDate = marketDate(
                execution.getSubmittedAt() != null ? execution.getSubmittedAt() : execution.getRequestedAt());
        Optional<Optional<KisDailyOrder>> looked;
        try {
            looked = coordinator.execute(approval.getUserId(), () -> orderHistoryService.findOrder(
                    approval.getUserId(), execution.getAccountId(), orderDate, execution.getExternalOrderId()));
        } catch (UserKisCoordinationException exception) {
            looked = Optional.empty();
        }
        if (looked.isEmpty()) {
            // 같은 사용자의 다른 증권사 작업이 진행 중이다. 이번에는 저장된 값을 쓴다.
            return execution;
        }

        Optional<OrderFillWriter.Fill> fill = looked.get().map(row -> fillOf(row, orderDate, marketDate(now)));
        OrderExecution updated = writer.record(execution.getExecutionId(), fill, now);
        log.atInfo()
                .addKeyValue("event", "order_fill_checked")
                .addKeyValue("approvalId", approval.getApprovalId())
                .addKeyValue("found", fill.isPresent())
                .addKeyValue("fillStatus", updated.getFillStatus())
                .log("Order fill checked");

        if (!before.equals(Fill.of(updated))) {
            OrderApprovalResponse card = OrderApprovalResponse.of(approval, now, updated);
            notifier.publish(approval.getUserId(), new OrderUpdateEvent(
                    approval.getChatId(),
                    approval.getMessageId(),
                    approval.getApprovalId(),
                    card.status().name(),
                    card.orderId(),
                    card.filledQty(),
                    card.filledPrice(),
                    null
            ));
        }
        return updated;
    }

    static boolean isOpen(OrderExecution execution) {
        return execution != null
                && execution.getStatus() == OrderExecutionStatus.SUBMITTED
                && execution.getExternalOrderId() != null
                && (execution.getFillStatus() == null || !execution.getFillStatus().isFinal());
    }

    private record Fill(OrderFillStatus status, int filledQty, Long avgFillPrice) {
        static Fill of(OrderExecution execution) {
            return new Fill(execution.getFillStatus(), execution.getFilledQty(), execution.getAvgFillPrice());
        }
    }

    static boolean needsCheck(OrderExecution execution, LocalDateTime now) {
        if (!isOpen(execution)) {
            return false;
        }
        return execution.getFillCheckedAt() == null
                || !execution.getFillCheckedAt().plus(RECHECK_INTERVAL).isAfter(now);
    }

    /**
     * 증권사 한 건 조회 결과를 체결 상태로 옮긴다.
     *
     * <p>당일 주문은 장이 끝나면 남은 수량이 취소 표시 없이 남는다. 주문한 날이 지났는데
     * 다 체결되지 않았으면 끝난 주문으로 정리해, 카드가 계속 "체결 대기"로 남지 않게 한다.</p>
     */
    static OrderFillWriter.Fill fillOf(KisDailyOrder row, LocalDate orderDate, LocalDate today) {
        boolean dayOver = orderDate.isBefore(today);
        OrderHistoryStatus status = OrderHistoryService.statusOf(row);
        OrderFillStatus fillStatus = switch (status) {
            case FILLED -> OrderFillStatus.FILLED;
            case CANCELLED, REJECTED -> OrderFillStatus.CANCELED;
            case PARTIAL -> dayOver ? OrderFillStatus.CANCELED : OrderFillStatus.PARTIAL;
            case PENDING -> dayOver ? OrderFillStatus.CANCELED : OrderFillStatus.PENDING;
        };
        Long avgPrice = row.avgFillPrice() > 0 ? row.avgFillPrice() : null;
        return new OrderFillWriter.Fill(fillStatus, Math.toIntExact(row.filledQty()), avgPrice);
    }

    private static LocalDate marketDate(LocalDateTime utc) {
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(MARKET_ZONE).toLocalDate();
    }
}
