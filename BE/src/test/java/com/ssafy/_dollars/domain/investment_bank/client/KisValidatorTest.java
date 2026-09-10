package com.ssafy._dollars.domain.investment_bank.client;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class KisValidatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String KIS_BASE_URL = "https://kis.example";
    private static final String APP_KEY = "test-app-key";
    private static final String SECRET_KEY = "test-app-secret";
    private static final String ACCOUNT_NUMBER = "12345678";
    private static final String ACCESS_TOKEN = "test-kis-access-token";

    private final Logger logger = (Logger) LoggerFactory.getLogger(KisValidator.class);
    private ListAppender<ILoggingEvent> appender;
    private MockRestServiceServer server;
    private KisValidator validator;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        validator = new KisValidator(builder, KIS_BASE_URL);

        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        server.verify();
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void logsSuccessfulTokenIssueWithoutSensitiveValues() {
        expectTokenRequest().andRespond(withSuccess(successResponse(), MediaType.APPLICATION_JSON));

        IbToken token = validator.validate(APP_KEY, SECRET_KEY, ACCOUNT_NUMBER);

        assertThat(token.accessToken()).isEqualTo(ACCESS_TOKEN);
        assertIntegrationLog(Level.INFO, "external_api_completed", "success", null);
        assertLogstashJson("external_api_completed", "success", null);
    }

    @Test
    void logsInvalidCredentialsAndPreservesBusinessException() {
        expectTokenRequest().andRespond(withBadRequest().body("invalid credentials"));

        assertBusinessException(ErrorCode.INVALID_IB_CREDENTIALS);

        assertIntegrationLog(Level.WARN, "external_api_failed", "failed", "INVALID_CREDENTIALS");
    }

    @Test
    void logsRateLimitAndPreservesBusinessException() {
        expectTokenRequest().andRespond(withBadRequest().body("EGW00133"));

        assertBusinessException(ErrorCode.IB_RATE_LIMITED);

        assertIntegrationLog(Level.WARN, "external_api_failed", "failed", "RATE_LIMITED");
        assertLogstashJson("external_api_failed", "failed", "RATE_LIMITED");
    }

    @Test
    void logsUnavailableAndPreservesBusinessException() {
        expectTokenRequest().andRespond(withServiceUnavailable());

        assertBusinessException(ErrorCode.IB_UNAVAILABLE);

        assertIntegrationLog(Level.WARN, "external_api_failed", "failed", "UNAVAILABLE");
    }

    private ResponseActions expectTokenRequest() {
        return server.expect(requestTo(KIS_BASE_URL + "/oauth2/tokenP"))
                .andExpect(method(HttpMethod.POST));
    }

    private void assertBusinessException(ErrorCode expectedErrorCode) {
        assertThatThrownBy(() -> validator.validate(APP_KEY, SECRET_KEY, ACCOUNT_NUMBER))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode)
                );
    }

    private void assertIntegrationLog(Level level, String eventName, String result, String reason) {
        ILoggingEvent event = singleEvent();
        Map<String, String> values = keyValues(event);

        assertThat(event.getLevel()).isEqualTo(level);
        assertThat(values)
                .containsEntry("event", eventName)
                .containsEntry("target", "KIS")
                .containsEntry("operation", "ISSUE_TOKEN")
                .containsEntry("result", result);
        assertThat(Long.parseLong(values.get("elapsedMs"))).isGreaterThanOrEqualTo(0);
        if (reason != null) {
            assertThat(values).containsEntry("reason", reason);
        } else {
            assertThat(values).doesNotContainKey("reason");
        }
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(event.getFormattedMessage() + event.getKeyValuePairs())
                .doesNotContain(APP_KEY, SECRET_KEY, ACCOUNT_NUMBER, ACCESS_TOKEN);
    }

    private ILoggingEvent singleEvent() {
        List<ILoggingEvent> events = appender.list;
        assertThat(events).hasSize(1);
        return events.get(0);
    }

    private Map<String, String> keyValues(ILoggingEvent event) {
        return event.getKeyValuePairs().stream()
                .collect(java.util.stream.Collectors.toMap(
                        pair -> pair.key,
                        pair -> String.valueOf(pair.value)
                ));
    }

    private void assertLogstashJson(String eventName, String result, String reason) {
        String json = formatAsLogstashJson(singleEvent());
        JsonNode fields;
        try {
            fields = OBJECT_MAPPER.readTree(json);
        } catch (Exception exception) {
            throw new AssertionError("Spring Boot Logstash formatter did not emit valid JSON", exception);
        }

        assertThat(fields.path("event").asText()).isEqualTo(eventName);
        assertThat(fields.path("target").asText()).isEqualTo("KIS");
        assertThat(fields.path("operation").asText()).isEqualTo("ISSUE_TOKEN");
        assertThat(fields.path("result").asText()).isEqualTo(result);
        assertThat(fields.path("elapsedMs").asLong()).isGreaterThanOrEqualTo(0);
        if (reason != null) {
            assertThat(fields.path("reason").asText()).isEqualTo(reason);
        } else {
            assertThat(fields.has("reason")).isFalse();
        }
        assertThat(json).doesNotContain(APP_KEY, SECRET_KEY, ACCOUNT_NUMBER, ACCESS_TOKEN);
    }

    private String formatAsLogstashJson(ILoggingEvent event) {
        LoggerContext context = new LoggerContext();
        context.putObject(Environment.class.getName(), new MockEnvironment());

        StructuredLogEncoder encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat("logstash");
        encoder.start();
        try {
            return new String(encoder.encode(event), StandardCharsets.UTF_8);
        } finally {
            encoder.stop();
            context.stop();
        }
    }

    private String successResponse() {
        return """
                {
                  "access_token": "%s",
                  "token_type": "Bearer",
                  "expires_in": 86400,
                  "access_token_token_expired": "2026-09-11 12:00:00"
                }
                """.formatted(ACCESS_TOKEN);
    }
}
