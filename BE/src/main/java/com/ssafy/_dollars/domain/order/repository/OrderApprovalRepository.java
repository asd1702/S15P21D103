package com.ssafy._dollars.domain.order.repository;

import com.ssafy._dollars.domain.order.entity.ApprovalStatus;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderApprovalRepository extends JpaRepository<OrderApproval, Long> {

    Optional<OrderApproval> findByApprovalId(String approvalId);

    List<OrderApproval> findByMessageIdIn(Collection<Long> messageIds);

    @Transactional
    @Modifying
    @Query("update OrderApproval a set a.status = :status, a.updatedAt = :now "
            + "where a.chatId = :chatId and a.status = 'READY' and a.approvalId <> :keptApprovalId")
    int supersedeOthers(
            @Param("chatId") Long chatId,
            @Param("keptApprovalId") String keptApprovalId,
            @Param("status") ApprovalStatus status,
            @Param("now") LocalDateTime now
    );
}
