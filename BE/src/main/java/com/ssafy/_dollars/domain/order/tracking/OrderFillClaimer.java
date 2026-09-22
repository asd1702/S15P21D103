package com.ssafy._dollars.domain.order.tracking;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * 이번에 확인할 주문을 고른다.
 *
 * <p>서버가 여러 대여도 한 주문은 한 서버만 확인하도록, 행을 잠근 채 고르고
 * {@code fill_checked_at} 을 지금으로 바꿔 둔다. 다른 서버는 잠긴 행을 건너뛰고,
 * 커밋 뒤에는 방금 확인한 주문으로 보고 다시 고르지 않는다.</p>
 */
@Component
public class OrderFillClaimer {

    private static final String CLAIMABLE_SQL = """
            SELECT execution_id
            FROM order_executions
            WHERE status = 'SUBMITTED'
              AND external_order_id IS NOT NULL
              AND (fill_status IS NULL OR fill_status IN ('PENDING', 'PARTIAL'))
              AND (fill_checked_at IS NULL OR fill_checked_at <= :staleBefore)
              AND submitted_at >= :since
            ORDER BY fill_checked_at NULLS FIRST, submitted_at
            FOR UPDATE SKIP LOCKED
            """;

    private static final String MARK_SQL = """
            UPDATE order_executions
            SET fill_checked_at = :now
            WHERE execution_id IN (:executionIds)
            """;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional
    @SuppressWarnings("unchecked")
    public List<String> claim(LocalDateTime now, LocalDateTime staleBefore, LocalDateTime since, int batchSize) {
        List<String> executionIds = entityManager.createNativeQuery(CLAIMABLE_SQL)
                .setParameter("staleBefore", staleBefore)
                .setParameter("since", since)
                .setMaxResults(batchSize)
                .getResultList();

        if (!executionIds.isEmpty()) {
            entityManager.createNativeQuery(MARK_SQL)
                    .setParameter("now", now)
                    .setParameter("executionIds", executionIds)
                    .executeUpdate();
        }
        return executionIds;
    }
}
