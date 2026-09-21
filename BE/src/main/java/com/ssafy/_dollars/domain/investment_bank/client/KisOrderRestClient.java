package com.ssafy._dollars.domain.investment_bank.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Apache/KIS domestic-stock cash-order adapter. */
@Component
@Slf4j
public class KisOrderRestClient implements KisOrderClient {

    private static final String DEMO_BASE_URL = "https://openapivts.koreainvestment.com:29443";
    private static final String ORDER_PATH = "/uapi/domestic-stock/v1/trading/order-cash";
    private static final String REAL_BUY_TR_ID = "TTTC0802U";
    private static final String REAL_SELL_TR_ID = "TTTC0801U";
    private static final String DEMO_BUY_TR_ID = "VTTC0802U";
    private static final String DEMO_SELL_TR_ID = "VTTC0801U";
    private static final List<String> AMBIGUOUS_CODES = List.of("EGW00201", "EGW00133", "EGW00123");

    private final Map<String, KisEnvironment> environments;

    @Autowired
    public KisOrderRestClient(
            RestClient.Builder builder,
            @Value("${ib.kis.base-url}") String realBaseUrl,
            @Value("${ib.kis.connect-timeout:3s}") Duration connectTimeout,
            @Value("${ib.kis.read-timeout:10s}") Duration readTimeout
    ) {
        this(builder, realBaseUrl, connectTimeout, readTimeout, true);
    }

    /** Package-private constructor for adapter tests using MockRestServiceServer. */
    KisOrderRestClient(RestClient.Builder builder, String realBaseUrl) {
        this(builder, realBaseUrl, null, null, false);
    }

    private KisOrderRestClient(
            RestClient.Builder builder,
            String realBaseUrl,
            Duration connectTimeout,
            Duration readTimeout,
            boolean configureTimeouts
    ) {
        this.environments = Map.of(
                "real", new KisEnvironment(
                        buildClient(builder, realBaseUrl, connectTimeout, readTimeout, configureTimeouts),
                        REAL_BUY_TR_ID, REAL_SELL_TR_ID),
                "demo", new KisEnvironment(
                        buildClient(builder, DEMO_BASE_URL, connectTimeout, readTimeout, configureTimeouts),
                        DEMO_BUY_TR_ID, DEMO_SELL_TR_ID)
        );
    }

    @Override
    public KisOrderResult placeOrder(KisOrderRequest request) {
        KisEnvironment environment = environments.get(request.tradingEnvironment());
        if (environment == null) {
            return KisOrderResult.rejected("INVALID_ENVIRONMENT");
        }

        String transactionId = request.side() == OrderSide.BUY
                ? environment.buyTransactionId()
                : environment.sellTransactionId();
        long startedAt = System.nanoTime();
        KisOrderResponse response;
        try {
            response = environment.client().post()
                    .uri(ORDER_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + request.accessToken())
                    .header("appkey", request.appKey())
                    .header("appsecret", request.secretKey())
                    .header("tr_id", transactionId)
                    .header("custtype", "P")
                    .body(Map.of(
                            "CANO", request.accountNumber(),
                            "ACNT_PRDT_CD", request.accountProductCode(),
                            "PDNO", request.symbol(),
                            "ORD_DVSN", orderDivision(request.orderType()),
                            "ORD_QTY", String.valueOf(request.quantity()),
                            "ORD_UNPR", orderUnitPrice(request)
                    ))
                    .retrieve()
                    .body(KisOrderResponse.class);
        } catch (HttpStatusCodeException exception) {
            String body = exception.getResponseBodyAsString();
            if (containsAmbiguousCode(body) || exception.getStatusCode().value() == HttpStatus.REQUEST_TIMEOUT.value()
                    || exception.getStatusCode().value() == 401
                    || exception.getStatusCode().value() == 429
                    || exception instanceof HttpServerErrorException) {
                logFailure(startedAt, "UNKNOWN");
                return KisOrderResult.unknown("KIS_ORDER_AMBIGUOUS");
            }
            if (exception instanceof HttpClientErrorException) {
                logFailure(startedAt, "REJECTED");
                return KisOrderResult.rejected("KIS_ORDER_REJECTED");
            }
            logFailure(startedAt, "UNKNOWN");
            return KisOrderResult.unknown("KIS_ORDER_AMBIGUOUS");
        } catch (RestClientException exception) {
            logFailure(startedAt, "UNKNOWN");
            return KisOrderResult.unknown("KIS_ORDER_AMBIGUOUS");
        }

        if (response == null) {
            logFailure(startedAt, "UNKNOWN");
            return KisOrderResult.unknown("KIS_ORDER_EMPTY_RESPONSE");
        }
        if (!"0".equals(response.returnCode())) {
            if (containsAmbiguousCode(response.messageCode())) {
                logFailure(startedAt, "UNKNOWN");
                return KisOrderResult.unknown("KIS_ORDER_AMBIGUOUS");
            }
            logFailure(startedAt, "REJECTED");
            return KisOrderResult.rejected(safeFailureCode(response.messageCode(), "KIS_ORDER_REJECTED"));
        }

        String externalOrderId = response.output() == null ? null : response.output().orderNumber();
        if (externalOrderId == null || externalOrderId.isBlank()) {
            logFailure(startedAt, "UNKNOWN");
            return KisOrderResult.unknown("KIS_ORDER_MISSING_ORDER_ID");
        }
        logSuccess(startedAt);
        return KisOrderResult.submitted(externalOrderId);
    }

    private static String orderDivision(OrderType orderType) {
        return orderType == OrderType.MARKET ? "01" : "00";
    }

    private static String orderUnitPrice(KisOrderRequest request) {
        return request.orderType() == OrderType.MARKET ? "0" : String.valueOf(request.price());
    }

    private static boolean containsAmbiguousCode(String value) {
        return value != null && AMBIGUOUS_CODES.stream().anyMatch(value::contains);
    }

    private static String safeFailureCode(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.matches("[A-Za-z0-9_-]{1,64}") ? value : fallback;
    }

    private void logSuccess(long startedAt) {
        log.atInfo()
                .addKeyValue("event", "external_api_completed")
                .addKeyValue("target", "KIS")
                .addKeyValue("operation", "ORDER_CASH")
                .addKeyValue("result", "SUBMITTED")
                .addKeyValue("elapsedMs", elapsedMs(startedAt))
                .log("KIS order request submitted");
    }

    private void logFailure(long startedAt, String result) {
        log.atWarn()
                .addKeyValue("event", "external_api_failed")
                .addKeyValue("target", "KIS")
                .addKeyValue("operation", "ORDER_CASH")
                .addKeyValue("result", result)
                .addKeyValue("elapsedMs", elapsedMs(startedAt))
                .log("KIS order request completed without submission");
    }

    private static long elapsedMs(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
    }

    private static RestClient buildClient(
            RestClient.Builder builder,
            String baseUrl,
            Duration connectTimeout,
            Duration readTimeout,
            boolean configureTimeouts
    ) {
        RestClient.Builder configured = builder.clone().baseUrl(baseUrl);
        if (configureTimeouts) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(connectTimeout);
            factory.setReadTimeout(readTimeout);
            configured.requestFactory(factory);
        }
        return configured.build();
    }

    private record KisEnvironment(RestClient client, String buyTransactionId, String sellTransactionId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KisOrderResponse(
            @JsonProperty("rt_cd") String returnCode,
            @JsonProperty("msg_cd") String messageCode,
            @JsonProperty("msg1") String message,
            @JsonProperty("output") Output output
    ) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        record Output(
                @JsonProperty("ODNO") String orderNumber,
                @JsonProperty("KRX_FWDG_ORD_ORGNO") String orderOrganizationNumber
        ) {
        }
    }
}
