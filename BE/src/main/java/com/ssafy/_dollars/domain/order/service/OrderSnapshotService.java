package com.ssafy._dollars.domain.order.service;

import com.ssafy._dollars.domain.order.dto.response.OrderSnapshotResponse;
import com.ssafy._dollars.domain.order.entity.OrderApproval;
import com.ssafy._dollars.domain.order.repository.OrderApprovalRepository;
import com.ssafy._dollars.domain.order.repository.OrderRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderSnapshotService {

    private final OrderApprovalRepository approvalRepository;
    private final OrderRepository orderRepository;

    public OrderSnapshotService(
            OrderApprovalRepository approvalRepository,
            OrderRepository orderRepository
    ) {
        this.approvalRepository = approvalRepository;
        this.orderRepository = orderRepository;
    }

    @Transactional(readOnly = true)
    public OrderSnapshotResponse getByApprovalId(Long userId, String approvalId) {
        OrderApproval approval = approvalRepository.findByApprovalId(approvalId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        return orderRepository.findByOrderApprovalId(approval.getId())
                .filter(order -> order.getUserId().equals(userId))
                .map(order -> OrderSnapshotResponse.from(approval, order))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
