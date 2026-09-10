package com.ssafy._dollars.domain.investment_bank.client;


import com.ssafy._dollars.domain.investment_bank.dto.response.KisIbTokenResponse;
import com.ssafy._dollars.domain.investment_bank.entity.IbCode;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
public class KisValidator implements IbKeyValidator {

    private static final String RATE_LIMIT_CODE = "EGW00133";   // 접근토큰 발급 1분 1회 제한
    private static final String TARGET = "KIS";
    private static final String OPERATION_ISSUE_TOKEN = "ISSUE_TOKEN";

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
        long startedAt = System.nanoTime();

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
                logFailure(startedAt, "UNAVAILABLE");
                throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
            }
            logSuccess(startedAt);
            return new IbToken(res.accessToken(), res.accessTokenExpired());

        } catch (HttpClientErrorException e) {
            if (e.getResponseBodyAsString().contains(RATE_LIMIT_CODE)) {
                logFailure(startedAt, "RATE_LIMITED");
                throw new BusinessException(ErrorCode.IB_RATE_LIMITED);
            }
            logFailure(startedAt, "INVALID_CREDENTIALS");
            throw new BusinessException(ErrorCode.INVALID_IB_CREDENTIALS);
        } catch (HttpServerErrorException | ResourceAccessException e) {
            logFailure(startedAt, "UNAVAILABLE");
            throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
        }
    }

    private void logSuccess(long startedAt) {
        long elapsedMs = elapsedMs(startedAt);
        log.atInfo()
                .addKeyValue("event", "external_api_completed")
                .addKeyValue("target", TARGET)
                .addKeyValue("operation", OPERATION_ISSUE_TOKEN)
                .addKeyValue("result", "success")
                .addKeyValue("elapsedMs", elapsedMs)
                .log(
                        "event=external_api_completed target={} operation={} result=success elapsedMs={}",
                        TARGET,
                        OPERATION_ISSUE_TOKEN,
                        elapsedMs
                );
    }

    private void logFailure(long startedAt, String reason) {
        long elapsedMs = elapsedMs(startedAt);
        log.atWarn()
                .addKeyValue("event", "external_api_failed")
                .addKeyValue("target", TARGET)
                .addKeyValue("operation", OPERATION_ISSUE_TOKEN)
                .addKeyValue("result", "failed")
                .addKeyValue("reason", reason)
                .addKeyValue("elapsedMs", elapsedMs)
                .log(
                        "event=external_api_failed target={} operation={} result=failed reason={} elapsedMs={}",
                        TARGET,
                        OPERATION_ISSUE_TOKEN,
                        reason,
                        elapsedMs
                );
    }

    private long elapsedMs(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
