package com.ssafy._dollars.domain.chat.service;

import com.ssafy._dollars.domain.chat.dto.response.ChatResponse;
import com.ssafy._dollars.domain.chat.entity.Chat;
import com.ssafy._dollars.domain.chat.repository.ChatRepository;
import com.ssafy._dollars.global.exception.BusinessException;
import com.ssafy._dollars.global.response.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    static final int TITLE_MAX_LENGTH = 50;
    static final String ELLIPSIS = "…";
    static final String CHAT_USER_FOREIGN_KEY = "fk_chats_user";

    private final ChatRepository chatRepository;

    public ChatResponse create(Long userId, String message) {
        String title = createTitle(message);
        Chat chat = saveChat(Chat.builder()
                .userId(userId)
                .title(title)
                .build());

        log.atInfo()
                .addKeyValue("event", "chat_create_completed")
                .addKeyValue("chatId", chat.getId())
                .addKeyValue("titleTruncated", !title.equals(message.strip()))
                .log("Chat created");

        return ChatResponse.from(chat);
    }

    static String createTitle(String message) {
        String stripped = message.strip();

        if (stripped.codePointCount(0, stripped.length()) <= TITLE_MAX_LENGTH) {
            return stripped;
        }

        int end = stripped.offsetByCodePoints(0, TITLE_MAX_LENGTH - 1);
        return stripped.substring(0, end) + ELLIPSIS;
    }

    private Chat saveChat(Chat chat) {
        try {
            return chatRepository.saveAndFlush(chat);
        } catch (DataIntegrityViolationException exception) {
            if (hasConstraint(exception, CHAT_USER_FOREIGN_KEY)) {
                log.atWarn()
                        .addKeyValue("event", "chat_create_failed")
                        .addKeyValue("reason", "USER_NOT_FOUND")
                        .addKeyValue("exception_type", exception.getClass().getSimpleName())
                        .log("Chat creation rejected because the user does not exist");
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            throw failure("DATA_INTEGRITY_VIOLATION", exception, ErrorCode.INTERNAL_ERROR);
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure("DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure("DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private BusinessException failure(String reason, RuntimeException exception, ErrorCode errorCode) {
        log.atError()
                .addKeyValue("event", "chat_create_failed")
                .addKeyValue("reason", reason)
                .addKeyValue("exception_type", exception.getClass().getSimpleName())
                .setCause(exception)
                .log("Chat creation failed");
        return new BusinessException(errorCode);
    }

    private static boolean hasConstraint(Throwable exception, String constraintName) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof ConstraintViolationException constraintViolation
                    && constraintName.equalsIgnoreCase(constraintViolation.getConstraintName())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
