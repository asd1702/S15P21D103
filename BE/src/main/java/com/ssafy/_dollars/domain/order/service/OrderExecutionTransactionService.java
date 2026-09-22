package com.ssafy._dollars.domain.order.service;

import com.ssafy._dollars.domain.account.crypto.CredentialEncryptionKeyRegistry;
import com.ssafy._dollars.domain.account.crypto.CredentialField;
import com.ssafy._dollars.domain.account.crypto.KisCredentialCrypto;
import com.ssafy._dollars.domain.account.entity.Account;
import com.ssafy._dollars.domain.account.repository.AccountRepository;
import com.ssafy._dollars.domain.investment_bank.client.KisOrderClient;
import com.ssafy._dollars.domain.order.dto.response.OrderExecutionResponse;
import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.entity.OrderExecution;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.domain.order.repository.OrderExecutionRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;

/** Transaction-only part of execution. No external HTTP call is made here. */
@Service
@Slf4j
public class OrderExecutionTransactionService {

    private static final short SUPPORTED_ENCRYPTION_FORMAT_VERSION = 1;
    private static final String BROKER_CODE = "KIS";

    private final OrderApprovalRepository orderApprovalRepository;
    private final OrderExecutionRepository orderExecutionRepository;
    private final AccountRepository accountRepository;
    private final CredentialEncryptionKeyRegistry keyRegistry;
    private final KisCredentialCrypto crypto;
    private final Clock clock;

    public OrderExecutionTransactionService(
            OrderApprovalRepository orderApprovalRepository,
            OrderExecutionRepository orderExecutionRepository,
            AccountRepository accountRepository,
            CredentialEncryptionKeyRegistry keyRegistry,
            KisCredentialCrypto crypto,
            Clock clock
    ) {
        this.orderApprovalRepository = orderApprovalRepository;
        this.orderExecutionRepository = orderExecutionRepository;
        this.accountRepository = accountRepository;
        this.keyRegistry = keyRegistry;
        this.crypto = crypto;
        this.clock = clock;
    }

    @Transactional
    public OrderExecutionReservation reserve(Long userId, String approvalId) {
        OrderApproval approval = orderApprovalRepository.findOwnedByApprovalIdForUpdate(approvalId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        if (approval.getStatus() != ApprovalStatus.APPROVED) {
            throw new BusinessException(ErrorCode.ORDER_APPROVAL_NOT_APPROVABLE);
        }

        OrderExecution existing = orderExecutionRepository.findByApprovalIdForUpdate(approvalId).orElse(null);
        if (existing != null) {
            return OrderExecutionReservation.existing(OrderExecutionResponse.from(existing));
        }

        LocalDateTime now = now();
        if (approval.isExpired(now)) {
            throw new BusinessException(ErrorCode.ORDER_APPROVAL_EXPIRED);
        }

        Account account = accountRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!approval.getEnvironment().toApiValue().equals(account.getTradingEnvironment())) {
            throw new BusinessException(ErrorCode.INVALID_IB_ACCOUNT);
        }
        if (account.getEncryptionFormatVersion() == null
                || account.getEncryptionFormatVersion() != SUPPORTED_ENCRYPTION_FORMAT_VERSION) {
            throw new IllegalStateException("unsupported credential encryption format");
        }

        OrderExecution execution = OrderExecution.requested(
                UUID.randomUUID().toString(),
                approval.getApprovalId(),
                userId,
                account.getAccountId(),
                approval.getEnvironment().toApiValue(),
                BROKER_CODE,
                now
        );
        execution.markExecuting();
        try {
            orderExecutionRepository.saveAndFlush(execution);
        } catch (DataIntegrityViolationException exception) {
            log.atWarn()
                    .addKeyValue("event", "order_execution_conflict")
                    .addKeyValue("approvalId", approvalId)
                    .log("Execution reservation conflicted with another writer");
            throw new BusinessException(ErrorCode.ORDER_EXECUTION_CONFLICT);
        }

        CredentialSnapshot credentials = decryptCredentials(account);
        KisOrderClient.KisOrderRequest requestTemplate = new KisOrderClient.KisOrderRequest(
                approval.getEnvironment().toApiValue(),
                null,
                credentials.appKey(),
                credentials.secretKey(),
                credentials.accountNumber(),
                account.getAccountProductCode(),
                approval.getSymbol(),
                approval.getSide(),
                approval.getQuantity(),
                approval.getOrderType(),
                approval.getPrice()
        );
        log.atInfo()
                .addKeyValue("event", "order_execution_reserved")
                .addKeyValue("executionId", execution.getExecutionId())
                .addKeyValue("approvalId", approvalId)
                .addKeyValue("userId", userId)
                .log("Order execution reserved");
        return new OrderExecutionReservation(
                OrderExecutionResponse.from(execution),
                true,
                execution.getExecutionId(),
                requestTemplate
        );
    }

    @Transactional
    public OrderExecutionResponse complete(
            String executionId,
            KisOrderClient.KisOrderResult result
    ) {
        OrderExecution execution = orderExecutionRepository.findByExecutionIdForUpdate(executionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (execution.getStatus() != com.ssafy._dollars.domain.order.entity.OrderExecutionStatus.EXECUTING) {
            return OrderExecutionResponse.from(execution);
        }

        KisOrderClient.KisOrderResult safeResult = result == null
                ? KisOrderClient.KisOrderResult.unknown("KIS_ORDER_EMPTY_RESULT")
                : result;
        switch (safeResult.status()) {
            case SUBMITTED -> execution.markSubmitted(safeResult.externalOrderId(), now());
            case REJECTED -> execution.markRejected(safeResult.failureCode());
            case UNKNOWN -> execution.markUnknown(safeResult.failureCode());
        }
        log.atInfo()
                .addKeyValue("event", "order_execution_completed")
                .addKeyValue("executionId", executionId)
                .addKeyValue("status", execution.getStatus())
                .addKeyValue("failureCode", execution.getFailureCode())
                .log("Order execution state recorded");
        return OrderExecutionResponse.from(execution);
    }

    /**
     * Rechecks the account snapshot after the user coordination lock is held.
     * The read transaction ends before the caller invokes KIS.
     */
    @Transactional(readOnly = true)
    public boolean isCurrentAccount(Long userId, String executionId) {
        OrderExecution execution = orderExecutionRepository.findByExecutionId(executionId).orElse(null);
        if (execution == null || !userId.equals(execution.getUserId())) {
            return false;
        }
        return accountRepository.findByUserId(userId)
                .filter(account -> account.getAccountId().equals(execution.getAccountId()))
                .filter(account -> account.getTradingEnvironment().equals(execution.getEnvironment()))
                .isPresent();
    }

    private CredentialSnapshot decryptCredentials(Account account) {
        byte[] key = keyRegistry.getKey(account.getEncryptionKeyId());
        byte[] encryptedAppKey = account.getEncryptedAppKey();
        byte[] encryptedSecretKey = account.getEncryptedSecretKey();
        byte[] encryptedAccountNumber = account.getEncryptedAccountNumber();
        try {
            return new CredentialSnapshot(
                    crypto.decrypt(key, encryptedAppKey, account.getUserId(), account.getIbId(),
                            account.getTradingEnvironment(), account.getAccountProductCode(),
                            account.getEncryptionKeyId(), CredentialField.APP_KEY),
                    crypto.decrypt(key, encryptedSecretKey, account.getUserId(), account.getIbId(),
                            account.getTradingEnvironment(), account.getAccountProductCode(),
                            account.getEncryptionKeyId(), CredentialField.SECRET_KEY),
                    crypto.decrypt(key, encryptedAccountNumber, account.getUserId(), account.getIbId(),
                            account.getTradingEnvironment(), account.getAccountProductCode(),
                            account.getEncryptionKeyId(), CredentialField.ACCOUNT_NUMBER)
            );
        } finally {
            Arrays.fill(key, (byte) 0);
            Arrays.fill(encryptedAppKey, (byte) 0);
            Arrays.fill(encryptedSecretKey, (byte) 0);
            Arrays.fill(encryptedAccountNumber, (byte) 0);
        }
    }

    // DB 시각은 UTC 로 저장한다. 시계에 어떤 시간대가 붙어 있어도 UTC 로 계산한다.
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private record CredentialSnapshot(String appKey, String secretKey, String accountNumber) {
    }
}
