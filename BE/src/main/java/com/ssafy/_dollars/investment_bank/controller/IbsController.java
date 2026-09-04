package com.ssafy._dollars.investment_bank.controller;


import com.ssafy._dollars.investment_bank.dto.response.IbsResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping(value = "/api/v1/ibs")
public class IbsController {


//   전제 등록할 수 있는 계좌 조회
    @GetMapping
    public ResponseEntity<IbsResponse> getIbs(){

    }
}
