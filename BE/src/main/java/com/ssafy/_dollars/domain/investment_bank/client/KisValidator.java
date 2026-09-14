package com.ssafy._dollars.domain.investment_bank.client;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ssafy._dollars.domain.investment_bank.dto.response.KisIbTokenResponse;
import com.ssafy._dollars.domain.investment_bank.entity.IbCode;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@Slf4j
public class KisValidator implements IbKeyValidator {

    private static final String RATE_LIMIT_CODE = "EGW00133";
    private static final String TARGET = "KIS";
    private static final String OPERATION_ISSUE_TOKEN = "ISSUE_TOKEN";
    private static final String OPERATION_VERIFY_ACCOUNT = "VERIFY_ACCOUNT";
    private static final String REAL_ENVIRONMENT = "real";
    private static final String DEMO_ENVIRONMENT = "demo";
    private static final String DEMO_BASE_URL = "https://openapivts.koreainvestment.com:29443";
    private static final String BALANCE_PATH = "/uapi/domestic-stock/v1/trading/inquire-balance";
    private static final String REAL_BALANCE_TR_ID = "TTTC8434R";
    private static final String DEMO_BALANCE_TR_ID = "VTTC8434R";

    private final Map<String, KisEnvironment> environments;

    @Autowired
    public KisValidator(
            RestClient.Builder builder,
            @Value("${ib.kis.base-url}") String realBaseUrl,
            @Value("${ib.kis.connect-timeout:3s}") Duration connectTimeout,
            @Value("${ib.kis.read-timeout:10s}") Duration readTimeout
    ) {
        this(builder, realBaseUrl, connectTimeout, readTimeout, true);
    }

    KisValidator(RestClient.Builder builder, String realBaseUrl) {
        this(builder, realBaseUrl, null, null, false);
    }

    private KisValidator(
            RestClient.Builder builder,
            String realBaseUrl,
            Duration connectTimeout,
            Duration readTimeout,
            boolean configureTimeouts
    ) {
        RestClient realClient = buildClient(
                builder,
                realBaseUrl,
                connectTimeout,
                readTimeout,
                configureTimeouts
        );
        RestClient demoClient = buildClient(
                builder,
                DEMO_BASE_URL,
                connectTimeout,
                readTimeout,
                configureTimeouts
        );
        this.environments = Map.of(
                REAL_ENVIRONMENT, new KisEnvironment(realClient, REAL_BALANCE_TR_ID),
                DEMO_ENVIRONMENT, new KisEnvironment(demoClient, DEMO_BALANCE_TR_ID)
        );
    }

    private static RestClient buildClient(
            RestClient.Builder builder,
            String baseUrl,
            Duration connectTimeout,
            Duration readTimeout,
            boolean configureTimeouts
    ) {
        RestClient.Builder configuredBuilder = builder.clone().baseUrl(baseUrl);
        if (configureTimeouts) {
            configuredBuilder.requestFactory(requestFactory(connectTimeout, readTimeout));
        }
        return configuredBuilder.build();
    }

    private static SimpleClientHttpRequestFactory requestFactory(
            Duration connectTimeout,
            Duration readTimeout
    ) {
        if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()
                || readTimeout == null || readTimeout.isZero() || readTimeout.isNegative()) {
            throw new IllegalArgumentException("KIS HTTP timeouts must be positive");
        }

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        return requestFactory;
    }

    @Override
    public IbCode supportIbId() {
        return IbCode.KIS;
    }

    @Override
    public IbToken issueToken(String appKey, String secretKey, String tradingEnvironment) {
        KisEnvironment environment = resolveEnvironment(tradingEnvironment);
        validateCredentials(appKey, secretKey);
        return issueToken(environment.client(), appKey, secretKey);
    }

    @Override
    public IbToken validate(
            String appKey,
            String secretKey,
            String accountNumber,
            String accountProductCode,
            String tradingEnvironment
    ) {
        KisEnvironment environment = resolveEnvironment(tradingEnvironment);
        validateCredentials(appKey, secretKey);
        validateAccountInput(accountNumber, accountProductCode);

        IbToken token = issueToken(appKey, secretKey, tradingEnvironment);
        verifyAccount(
                environment,
                token,
                appKey,
                secretKey,
                accountNumber,
                accountProductCode
        );
        return token;
    }

    private IbToken issueToken(RestClient client, String appKey, String secretKey) {
        long startedAt = System.nanoTime();

        try {
            KisIbTokenResponse response = client.post()
                    .uri("/oauth2/tokenP")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "grant_type", "client_credentials",
                            "appkey", appKey,
                            "appsecret", secretKey
                    ))
                    .retrieve()
                    .body(KisIbTokenResponse.class);

            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                logFailure(startedAt, OPERATION_ISSUE_TOKEN, "UNAVAILABLE");
                throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
            }

            logSuccess(startedAt, OPERATION_ISSUE_TOKEN);
            return new IbToken(response.accessToken(), response.accessTokenExpired());
        } catch (HttpClientErrorException exception) {
            if (isRateLimited(exception)) {
                logFailure(startedAt, OPERATION_ISSUE_TOKEN, "RATE_LIMITED");
                throw new BusinessException(ErrorCode.IB_RATE_LIMITED);
            }
            logFailure(startedAt, OPERATION_ISSUE_TOKEN, "INVALID_CREDENTIALS");
            throw new BusinessException(ErrorCode.INVALID_IB_CREDENTIALS);
        } catch (HttpServerErrorException | ResourceAccessException exception) {
            logFailure(startedAt, OPERATION_ISSUE_TOKEN, "UNAVAILABLE");
            throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
        } catch (RestClientException exception) {
            logFailure(startedAt, OPERATION_ISSUE_TOKEN, "UNAVAILABLE");
            throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
        }
    }

    private void verifyAccount(
            KisEnvironment environment,
            IbToken token,
            String appKey,
            String secretKey,
            String accountNumber,
            String accountProductCode
    ) {
        long startedAt = System.nanoTime();

        try {
            KisBalanceResponse response = environment.client().get()
                    .uri(uriBuilder -> uriBuilder
                            .path(BALANCE_PATH)
                            .queryParam("CANO", accountNumber)
                            .queryParam("ACNT_PRDT_CD", accountProductCode)
                            .queryParam("AFHR_FLPR_YN", "N")
                            .queryParam("OFL_YN", "")
                            .queryParam("INQR_DVSN", "02")
                            .queryParam("UNPR_DVSN", "01")
                            .queryParam("FUND_STTL_ICLD_YN", "N")
                            .queryParam("FNCG_AMT_AUTO_RDPT_YN", "N")
                            .queryParam("PRCS_DVSN", "00")
                            .queryParam("CTX_AREA_FK100", "")
                            .queryParam("CTX_AREA_NK100", "")
                            .build())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.accessToken())
                    .header("appkey", appKey)
                    .header("appsecret", secretKey)
                    .header("tr_id", environment.balanceTrId())
                    .header("custtype", "P")
                    .retrieve()
                    .body(KisBalanceResponse.class);

            if (response == null || !"0".equals(response.returnCode())) {
                logFailure(startedAt, OPERATION_VERIFY_ACCOUNT, "INVALID_ACCOUNT");
                throw new BusinessException(ErrorCode.INVALID_IB_ACCOUNT);
            }

            logSuccess(startedAt, OPERATION_VERIFY_ACCOUNT);
        } catch (HttpClientErrorException exception) {
            if (isRateLimited(exception)) {
                logFailure(startedAt, OPERATION_VERIFY_ACCOUNT, "RATE_LIMITED");
                throw new BusinessException(ErrorCode.IB_RATE_LIMITED);
            }
            logFailure(startedAt, OPERATION_VERIFY_ACCOUNT, "INVALID_ACCOUNT");
            throw new BusinessException(ErrorCode.INVALID_IB_ACCOUNT);
        } catch (HttpServerErrorException | ResourceAccessException exception) {
            logFailure(startedAt, OPERATION_VERIFY_ACCOUNT, "UNAVAILABLE");
            throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
        } catch (RestClientException exception) {
            logFailure(startedAt, OPERATION_VERIFY_ACCOUNT, "UNAVAILABLE");
            throw new BusinessException(ErrorCode.IB_UNAVAILABLE);
        }
    }

    private KisEnvironment resolveEnvironment(String tradingEnvironment) {
        KisEnvironment environment = environments.get(tradingEnvironment);
        if (environment == null) {
            throw new BusinessException(ErrorCode.INVALID_IB_ACCOUNT);
        }
        return environment;
    }

    private void validateCredentials(String appKey, String secretKey) {
        if (appKey == null || appKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_IB_CREDENTIALS);
        }
    }

    private void validateAccountInput(
            String accountNumber,
            String accountProductCode
    ) {
        if (accountNumber == null || !accountNumber.matches("[0-9]{8}")) {
            throw new BusinessException(ErrorCode.INVALID_IB_ACCOUNT);
        }
        if (accountProductCode == null || !accountProductCode.matches("[0-9]{2}")) {
            throw new BusinessException(ErrorCode.INVALID_IB_ACCOUNT);
        }
    }

    private boolean isRateLimited(HttpClientErrorException exception) {
        return exception.getStatusCode().value() == 429
                || exception.getResponseBodyAsString().contains(RATE_LIMIT_CODE);
    }

    private void logSuccess(long startedAt, String operation) {
        long elapsedMs = elapsedMs(startedAt);
        log.atInfo()
                .addKeyValue("event", "external_api_completed")
                .addKeyValue("target", TARGET)
                .addKeyValue("operation", operation)
                .addKeyValue("result", "success")
                .addKeyValue("elapsedMs", elapsedMs)
                .log(
                        "event=external_api_completed target={} operation={} result=success elapsedMs={}",
                        TARGET,
                        operation,
                        elapsedMs
                );
    }

    private void logFailure(long startedAt, String operation, String reason) {
        long elapsedMs = elapsedMs(startedAt);
        log.atWarn()
                .addKeyValue("event", "external_api_failed")
                .addKeyValue("target", TARGET)
                .addKeyValue("operation", operation)
                .addKeyValue("result", "failed")
                .addKeyValue("reason", reason)
                .addKeyValue("elapsedMs", elapsedMs)
                .log(
                        "event=external_api_failed target={} operation={} result=failed reason={} elapsedMs={}",
                        TARGET,
                        operation,
                        reason,
                        elapsedMs
                );
    }

    private long elapsedMs(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private record KisEnvironment(RestClient client, String balanceTrId) {
    }

    private record KisBalanceResponse(
            @JsonProperty("rt_cd") String returnCode,
            @JsonProperty("msg_cd") String messageCode,
            @JsonProperty("msg1") String message
    ) {
    }
}
