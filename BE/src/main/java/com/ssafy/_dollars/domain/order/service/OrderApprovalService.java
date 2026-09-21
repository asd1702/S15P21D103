package com.ssafy._dollars.domain.order.service;

import com.ssafy._dollars.domain.order.dto.request.OrderApprovalCommand;
import com.ssafy._dollars.domain.order.dto.response.OrderApprovalResponse;
import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderType;
import com.ssafy._dollars.domain.order.entity.TradeEnvironment;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderApprovalService {

    private static final String SAVE_FAILED_EVENT = "order_approval_save_failed";

    private final OrderApprovalRepository orderApprovalRepository;
    private final Clock clock;

    public OrderApprovalResponse save(
            Long userId,
            Long chatId,
            Long messageId,
            OrderApprovalCommand command
    ) {
        OrderApproval existing = findByApprovalId(command.approvalId());
        if (existing != null) {
            log.atInfo()
                    .addKeyValue("event", "order_approval_already_stored")
                    .addKeyValue("approvalId", command.approvalId())
                    .log("Approval already stored, keeping the first one");
            return OrderApprovalResponse.of(existing, LocalDateTime.now(clock));
        }

        OrderApproval approval = saveApproval(toEntity(userId, chatId, messageId, command));
        supersedeOthers(chatId, approval.getApprovalId());

        log.atInfo()
                .addKeyValue("event", "order_approval_stored")
                .addKeyValue("approvalId", approval.getApprovalId())
                .addKeyValue("chatId", chatId)
                .addKeyValue("messageId", messageId)
                .addKeyValue("environment", approval.getEnvironment())
                .log("Order approval stored");

        return OrderApprovalResponse.of(approval, LocalDateTime.now(clock));
    }

    public Map<Long, OrderApprovalResponse> findByMessageIds(Collection<Long> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }

        LocalDateTime now = LocalDateTime.now(clock);
        List<OrderApproval> approvals = findAllByMessageIds(messageIds);

        return approvals.stream()
                .collect(Collectors.toMap(
                        OrderApproval::getMessageId,
                        approval -> OrderApprovalResponse.of(approval, now),
                        (first, second) -> second
                ));
    }

    private OrderApproval toEntity(
            Long userId,
            Long chatId,
            Long messageId,
            OrderApprovalCommand command
    ) {
        OrderType orderType = parseOrderType(command.orderType());
        Long price = command.price();

        if (orderType == OrderType.LIMIT && (price == null || price < 1)) {
            throw rejected("LIMIT_PRICE_REQUIRED", command.approvalId());
        }
        if (orderType == OrderType.MARKET && price != null) {
            throw rejected("MARKET_PRICE_NOT_ALLOWED", command.approvalId());
        }

        return OrderApproval.builder()
                .approvalId(command.approvalId())
                .userId(userId)
                .chatId(chatId)
                .messageId(messageId)
                .environment(TradeEnvironment.from(command.env()))
                .symbol(command.symbol())
                .stockName(command.name() == null ? command.symbol() : command.name())
                .side(parseSide(command.side()))
                .quantity(command.qty())
                .orderType(orderType)
                .price(price)
                .estimatedAmount(command.estimatedAmount())
                .estimate(Boolean.TRUE.equals(command.isEstimate()))
                .referencePrice(command.referencePrice())
                .worstCaseAmount(command.worstCaseAmount())
                .fullSell(Boolean.TRUE.equals(command.isFullSell()))
                .profitLoss(command.profitLoss())
                .profitLossRate(command.profitLossRate())
                .warnings(command.warnings())
                .expiresAt(parseExpiresAt(command.expiresAt(), command.approvalId()))
                .build();
    }

    private OrderSide parseSide(String value) {
        try {
            return OrderSide.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private OrderType parseOrderType(String value) {
        try {
            return OrderType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private LocalDateTime parseExpiresAt(String value, String approvalId) {
        try {
            return OffsetDateTime.parse(value)
                    .withOffsetSameInstant(ZoneOffset.UTC)
                    .toLocalDateTime();
        } catch (DateTimeParseException exception) {
            throw rejected("EXPIRES_AT_INVALID", approvalId);
        }
    }

    private OrderApproval findByApprovalId(String approvalId) {
        try {
            return orderApprovalRepository.findByApprovalId(approvalId).orElse(null);
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure("DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure("DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private List<OrderApproval> findAllByMessageIds(Collection<Long> messageIds) {
        try {
            return orderApprovalRepository.findByMessageIdIn(messageIds);
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure("DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure("DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private OrderApproval saveApproval(OrderApproval approval) {
        try {
            return orderApprovalRepository.saveAndFlush(approval);
        } catch (DataIntegrityViolationException exception) {
            OrderApproval stored = findByApprovalId(approval.getApprovalId());
            if (stored != null) {
                return stored;
            }
            throw failure("APPROVAL_CONFLICT", exception, ErrorCode.INTERNAL_ERROR);
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure("DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure("DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private void supersedeOthers(Long chatId, String keptApprovalId) {
        try {
            int superseded = orderApprovalRepository.supersedeOthers(
                    chatId,
                    keptApprovalId,
                    ApprovalStatus.SUPERSEDED,
                    LocalDateTime.now(clock)
            );
            if (superseded > 0) {
                log.atInfo()
                        .addKeyValue("event", "order_approval_superseded")
                        .addKeyValue("chatId", chatId)
                        .addKeyValue("count", superseded)
                        .log("Previous approvals can no longer be used");
            }
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure("DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure("DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private BusinessException rejected(String reason, String approvalId) {
        log.atWarn()
                .addKeyValue("event", SAVE_FAILED_EVENT)
                .addKeyValue("reason", reason)
                .addKeyValue("approvalId", approvalId)
                .log("Order approval rejected");
        return new BusinessException(ErrorCode.INVALID_INPUT);
    }

    private BusinessException failure(String reason, RuntimeException exception, ErrorCode errorCode) {
        log.atError()
                .addKeyValue("event", SAVE_FAILED_EVENT)
                .addKeyValue("reason", reason)
                .addKeyValue("exception_type", exception.getClass().getSimpleName())
                .setCause(exception)
                .log("Order approval request failed");
        return new BusinessException(errorCode);
    }
}
