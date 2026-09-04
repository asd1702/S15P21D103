package com.ssafy._dollars.domain.investment_bank.controller;


import com.ssafy._dollars.domain.investment_bank.dto.response.IbsResponse;
import com.ssafy._dollars.domain.investment_bank.service.IbsService;
import com.ssafy._dollars.global.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping(value = "/api/v1/ibs")
public class IbsController {

    private final IbsService ibsService;

//   전제 등록할 수 있는 계좌 조회
    @GetMapping
    public ApiResponse<List<IbsResponse>> getIbs(){
        return ApiResponse.ok(ibsService.getIbs());
    }
}
