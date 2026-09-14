package com.ssafy._dollars.domain.chat.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ssafy._dollars.domain.chat.dto.response.ChatResponse;
import com.ssafy._dollars.domain.chat.entity.Chat;
import com.ssafy._dollars.domain.chat.repository.ChatRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.CannotCreateTransactionException;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    private static final Long USER_ID = 1L;
    private static final String MESSAGE = "삼성전자 5주 매수 준비해줘";

    @Mock
    ChatRepository chatRepository;

    private ChatService chatService;
    private final Logger logger = (Logger) LoggerFactory.getLogger(ChatService.class);
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        chatService = new ChatService(chatRepository);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    @DisplayName("50자 이하 메시지는 그대로 제목이 된다")
    void keepsShortMessage() {
        assertThat(ChatService.createTitle("삼성전자 5주 매수 준비해줘"))
                .isEqualTo("삼성전자 5주 매수 준비해줘");
    }

    @Test
    @DisplayName("앞뒤 공백은 제거한다")
    void stripsWhitespace() {
        assertThat(ChatService.createTitle("   오늘 시장 알려줘  "))
                .isEqualTo("오늘 시장 알려줘");
    }

    @Test
    @DisplayName("정확히 50자면 자르지 않는다")
    void keepsExactlyFifty() {
        String fifty = "가".repeat(50);

        assertThat(ChatService.createTitle(fifty)).isEqualTo(fifty);
    }

    @Test
    @DisplayName("50자를 넘으면 49자 + 말줄임표로 총 50자가 된다")
    void truncatesWithEllipsis() {
        String title = ChatService.createTitle("가".repeat(51));

        assertThat(title).isEqualTo("가".repeat(49) + "…");
        assertThat(title.codePointCount(0, title.length())).isEqualTo(50);
    }

    @Test
    @DisplayName("이모지가 경계에 걸려도 반쪽으로 깨지지 않는다")
    void doesNotSplitSurrogatePair() {
        String title = ChatService.createTitle("😀".repeat(60));

        assertThat(title).isEqualTo("😀".repeat(49) + "…");
        assertThat(title.codePointCount(0, title.length())).isEqualTo(50);
    }

    @Test
    @DisplayName("저장에 성공하면 chat_create_completed 로그를 남기고 메시지 내용은 남기지 않는다")
    void logsCompletedEventWithoutMessageContent() {
        givenSavedWithId(7L);

        ChatResponse response = chatService.create(USER_ID, MESSAGE);

        assertThat(response.chatId()).isEqualTo(7L);
        assertThat(response.chatTitle()).isEqualTo(MESSAGE);

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(keyValues(event))
                .containsEntry("event", "chat_create_completed")
                .containsEntry("chatId", "7")
                .containsEntry("titleTruncated", "false")
                .doesNotContainKey("userId");
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(loggedText(event)).doesNotContain(MESSAGE);
    }

    @Test
    @DisplayName("제목이 잘리면 titleTruncated=true 로 남긴다")
    void logsTitleTruncated() {
        givenSavedWithId(8L);

        chatService.create(USER_ID, "가".repeat(60));

        assertThat(keyValues(singleEvent())).containsEntry("titleTruncated", "true");
    }

    @Test
    @DisplayName("사용자 FK 위반이면 UNAUTHORIZED 로 바꾸고 WARN 로그를 남긴다")
    void mapsUserForeignKeyViolationToUnauthorized() {
        given(chatRepository.saveAndFlush(any(Chat.class))).willThrow(
                constraintViolation("fk_chats_user")
        );

        assertThatThrownBy(() -> chatService.create(USER_ID, MESSAGE))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED)
                );

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(keyValues(event))
                .containsEntry("event", "chat_create_failed")
                .containsEntry("reason", "USER_NOT_FOUND")
                .containsEntry("exception_type", "DataIntegrityViolationException");
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(loggedText(event)).doesNotContain(MESSAGE);
    }

    @Test
    @DisplayName("다른 무결성 위반은 INTERNAL_ERROR 로 바꾸고 원인과 함께 ERROR 로그를 남긴다")
    void mapsOtherIntegrityViolationToInternalError() {
        given(chatRepository.saveAndFlush(any(Chat.class))).willThrow(
                constraintViolation("some_other_constraint")
        );

        assertThatThrownBy(() -> chatService.create(USER_ID, MESSAGE))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR)
                );

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(keyValues(event))
                .containsEntry("event", "chat_create_failed")
                .containsEntry("reason", "DATA_INTEGRITY_VIOLATION");
        assertThat(event.getThrowableProxy()).isNotNull();
    }

    @ParameterizedTest(name = "{0} -> SERVICE_UNAVAILABLE")
    @MethodSource("unavailableFailures")
    @DisplayName("DB 연결 실패나 타임아웃은 SERVICE_UNAVAILABLE 로 바꾸고 ERROR 로그를 남긴다")
    void mapsDatabaseUnavailableToServiceUnavailable(String exceptionType, RuntimeException failure) {
        given(chatRepository.saveAndFlush(any(Chat.class))).willThrow(failure);

        assertThatThrownBy(() -> chatService.create(USER_ID, MESSAGE))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)
                );

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(keyValues(event))
                .containsEntry("event", "chat_create_failed")
                .containsEntry("reason", "DATABASE_UNAVAILABLE")
                .containsEntry("exception_type", exceptionType);
        assertThat(event.getThrowableProxy()).isNotNull();
    }

    static Stream<Arguments> unavailableFailures() {
        return Stream.of(
                Arguments.of(
                        "CannotGetJdbcConnectionException",
                        new CannotGetJdbcConnectionException("connection refused")
                ),
                Arguments.of(
                        "CannotCreateTransactionException",
                        new CannotCreateTransactionException("could not open connection")
                ),
                Arguments.of(
                        "QueryTimeoutException",
                        new QueryTimeoutException("query timeout")
                )
        );
    }

    @Test
    @DisplayName("그 밖의 DB 오류는 INTERNAL_ERROR 로 바꾸고 ERROR 로그를 남긴다")
    void mapsOtherDataAccessFailureToInternalError() {
        given(chatRepository.saveAndFlush(any(Chat.class))).willThrow(
                new InvalidDataAccessResourceUsageException("bad grammar")
        );

        assertThatThrownBy(() -> chatService.create(USER_ID, MESSAGE))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR)
                );

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(keyValues(event))
                .containsEntry("event", "chat_create_failed")
                .containsEntry("reason", "DATABASE_ERROR")
                .containsEntry("exception_type", "InvalidDataAccessResourceUsageException");
    }

    @Test
    @DisplayName("DB 예외가 아니면 감싸지 않고 그대로 전파해 전역 핸들러가 처리하게 한다")
    void doesNotSwallowNonDatabaseFailures() {
        IllegalStateException failure = new IllegalStateException("unexpected");
        given(chatRepository.saveAndFlush(any(Chat.class))).willThrow(failure);

        assertThatThrownBy(() -> chatService.create(USER_ID, MESSAGE)).isSameAs(failure);
        assertThat(appender.list).isEmpty();
    }

    private void givenSavedWithId(Long chatId) {
        given(chatRepository.saveAndFlush(any(Chat.class))).willAnswer(invocation -> {
            Chat chat = invocation.getArgument(0);
            ReflectionTestUtils.setField(chat, "id", chatId);
            return chat;
        });
    }

    private static DataIntegrityViolationException constraintViolation(String constraintName) {
        return new DataIntegrityViolationException(
                "could not execute statement",
                new ConstraintViolationException(
                        "could not execute statement",
                        new SQLException("constraint violation"),
                        "insert into chats",
                        constraintName
                )
        );
    }

    private ILoggingEvent singleEvent() {
        List<ILoggingEvent> events = appender.list;
        assertThat(events).hasSize(1);
        return events.get(0);
    }

    private Map<String, String> keyValues(ILoggingEvent event) {
        return event.getKeyValuePairs().stream()
                .collect(Collectors.toMap(
                        pair -> pair.key,
                        pair -> String.valueOf(pair.value)
                ));
    }

    private String loggedText(ILoggingEvent event) {
        return event.getFormattedMessage() + " " + keyValues(event).values();
    }
}
