package com.ssafy._dollars.domain.investment_bank.client;


import com.ssafy._dollars.domain.investment_bank.dto.response.KisIbTokenResponse;
import com.ssafy._dollars.domain.investment_bank.entity.IbCode;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Component
public class KisValidator implements IbKeyValidator{

    private static final String RATE_LIMIT_CODE = "EGW00133";   // 접근토큰 발급 1분 1회 제한

    private final RestClient restClient;

    public KisValidator(RestClient.Builder builder,
                        @Value("${ib.kis.base-url}") String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    @Override
    public IbCode supportIbId() {
        return IbCode.KIS;
    }

    @Override
    public IbToken validate(String appKey, String secretKey, String accountNumber) {
        try {
            KisIbTokenResponse res = restClient.post()
                    .uri("/oauth2/tokenP")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "grant_type", "client_credentials",
                            "appkey", appKey,
                            "appsecret", secretKey))
                    .retrieve()
                    .body(KisIbTokenResponse.class);

            if (res == null || res.accessToken() == null) {
                throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
            }
            return new IbToken(res.accessToken(), res.accessTokenExpired());

        } catch (HttpClientErrorException e) {
            if (e.getResponseBodyAsString().contains(RATE_LIMIT_CODE)) {
                throw new BusinessException(ErrorCode.IB_RATE_LIMITED);
            }
            throw new BusinessException(ErrorCode.INVALID_IB_CREDENTIALS);
        } catch (HttpServerErrorException | ResourceAccessException e) {
            throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
        }
    }
}
