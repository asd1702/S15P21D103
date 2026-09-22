package com.ssafy._dollars.domain.order.repository;

import com.ssafy._dollars.domain.order.entity.OrderExecution;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderExecutionRepository extends JpaRepository<OrderExecution, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OrderExecution e where e.approvalId = :approvalId")
    Optional<OrderExecution> findByApprovalIdForUpdate(@Param("approvalId") String approvalId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OrderExecution e where e.executionId = :executionId")
    Optional<OrderExecution> findByExecutionIdForUpdate(@Param("executionId") String executionId);

    Optional<OrderExecution> findByExecutionId(String executionId);

    Optional<OrderExecution> findByApprovalId(String approvalId);

    List<OrderExecution> findByApprovalIdIn(Collection<String> approvalIds);
}
