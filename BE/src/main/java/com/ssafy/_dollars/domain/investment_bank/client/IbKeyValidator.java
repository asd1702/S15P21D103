package com.ssafy._dollars.domain.investment_bank.client;


import com.ssafy._dollars.domain.investment_bank.entity.IbCode;

public interface IbKeyValidator {
    IbCode supportIbId();

    /**
     * 증권사에 키를 제출해 유효성을 확인하고, 발급된 토큰을 돌려준다.
     * 실패 시 BusinessException (INVALID_IB_CREDENTIALS / IB_RATE_LIMITED / IB_UNAVAILABLE)
     */
    IbToken validate(String appKey, String secretKey, String accountNumber);
}
