package com.ssafy._dollars.domain.investment_bank.client;

import com.ssafy._dollars.domain.order.entity.OrderSide;
import com.ssafy._dollars.domain.order.entity.OrderType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.REQUEST_TIMEOUT;

class KisOrderRestClientTest {

    private KisOrderRestClient client;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new KisOrderRestClient(builder, "https://kis.example");
    }

    @Test
    void mapsKisSuccessToSubmittedAndUsesBuyTransactionId() {
        server.expect(requestTo("https://kis.example/uapi/domestic-stock/v1/trading/order-cash"))
                .andExpect(method(POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer access-token"))
                .andExpect(header("appkey", "app-key"))
                .andExpect(header("appsecret", "secret-key"))
                .andExpect(header("tr_id", "TTTC0802U"))
                .andRespond(withSuccess("""
                        {"rt_cd":"0","msg_cd":"0","output":{"ODNO":"12345"}}
                        """, MediaType.APPLICATION_JSON));

        KisOrderClient.KisOrderResult result = client.placeOrder(request(OrderSide.BUY));

        assertThat(result.status()).isEqualTo(KisOrderClient.KisOrderResult.Status.SUBMITTED);
        assertThat(result.externalOrderId()).isEqualTo("12345");
        server.verify();
    }

    @Test
    void mapsExplicitHttpBusinessRejectionToRejected() {
        server.expect(requestTo("https://kis.example/uapi/domestic-stock/v1/trading/order-cash"))
                .andRespond(withStatus(BAD_REQUEST).body("invalid order"));

        KisOrderClient.KisOrderResult result = client.placeOrder(request(OrderSide.SELL));

        assertThat(result.status()).isEqualTo(KisOrderClient.KisOrderResult.Status.REJECTED);
        server.verify();
    }

    @Test
    void mapsServerFailureToUnknown() {
        server.expect(requestTo("https://kis.example/uapi/domestic-stock/v1/trading/order-cash"))
                .andRespond(withServerError());

        KisOrderClient.KisOrderResult result = client.placeOrder(request(OrderSide.BUY));

        assertThat(result.status()).isEqualTo(KisOrderClient.KisOrderResult.Status.UNKNOWN);
        server.verify();
    }

    @Test
    void mapsHttpRequestTimeoutToUnknown() {
        server.expect(requestTo("https://kis.example/uapi/domestic-stock/v1/trading/order-cash"))
                .andRespond(withStatus(REQUEST_TIMEOUT));

        KisOrderClient.KisOrderResult result = client.placeOrder(request(OrderSide.BUY));

        assertThat(result.status()).isEqualTo(KisOrderClient.KisOrderResult.Status.UNKNOWN);
        server.verify();
    }

    private KisOrderClient.KisOrderRequest request(OrderSide side) {
        return new KisOrderClient.KisOrderRequest(
                "real", "access-token", "app-key", "secret-key", "01234567", "01",
                "005930", side, 1, OrderType.LIMIT, 100L
        );
    }
}
