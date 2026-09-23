package com.ssafy._dollars.domain.order.notification;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.stereotype.Service;

import com.ssafy._dollars.domain.order.dto.response.OrderApprovalResponse;
import com.ssafy._dollars.domain.order.entity.Order;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.domain.order.repository.OrderExecutionRepository;
import com.ssafy._dollars.domain.order.repository.OrderRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 대사가 주문 상태를 바꿨을 때, 그 결과를 보고 있는 사용자 화면으로 밀어 준다.
 *
 * <p>알림은 곁다리다. 여기서 문제가 생겨도 대사는 그대로 진행돼야 하므로 예외를 밖으로 던지지 않는다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderCardNotificationService {

    private final OrderRepository orderRepository;
    private final OrderApprovalRepository orderApprovalRepository;
    private final OrderExecutionRepository orderExecutionRepository;
    private final OrderUpdateNotifier notifier;
    private final Clock clock;

    public void notifyOrderChanged(Long orderId) {
        try {
            publish(orderId);
        } catch (RuntimeException exception) {
            log.atWarn()
                    .addKeyValue("event", "order_card_notification_failed")
                    .addKeyValue("orderId", orderId)
                    .setCause(exception)
                    .log("Failed to notify order card update");
        }
    }

    private void publish(Long orderId) {
        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            return;
        }
        OrderApproval approval = orderApprovalRepository.findById(order.getOrderApprovalId()).orElse(null);
        if (approval == null) {
            return;
        }
        OrderExecution execution = orderExecutionRepository.findById(order.getOrderExecutionId()).orElse(null);
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        OrderApprovalResponse card = OrderApprovalResponse.of(approval, now, execution, order);

        notifier.publish(approval.getUserId(), new OrderUpdateEvent(
                approval.getChatId(),
                approval.getMessageId(),
                approval.getApprovalId(),
                card.status().name(),
                card.orderId(),
                card.filledQty(),
                card.filledPrice(),
                card.failureCode()
        ));
    }
}
