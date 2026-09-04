package com.ssafy._dollars.domain.investment_bank.service;

import com.ssafy._dollars.domain.investment_bank.dto.response.IbsResponse;
import com.ssafy._dollars.domain.investment_bank.repository.IbsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class IbsService {

    private final IbsRepository ibsRepository;

    @Transactional(readOnly = true)
    public List<IbsResponse> getIbs(){
        return ibsRepository.findAll()
                .stream()
                .map(IbsResponse::from)
                .toList();
    }
}
