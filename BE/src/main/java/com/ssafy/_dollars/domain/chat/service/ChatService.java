package com.ssafy._dollars.domain.chat.service;

import com.ssafy._dollars.domain.chat.dto.response.ChatPageResponse;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    static final int TITLE_MAX_LENGTH = 50;
    static final String ELLIPSIS = "…";
    static final String CHAT_USER_FOREIGN_KEY = "fk_chats_user";

    private static final String CREATE_FAILED_EVENT = "chat_create_failed";
    private static final String LIST_FAILED_EVENT = "chat_list_failed";
    private static final String DELETE_FAILED_EVENT = "chat_delete_failed";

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

    public ChatPageResponse getChats(Long userId, Long cursor, int size) {
        long cursorId = cursor == null ? Long.MAX_VALUE : cursor;
        Slice<Chat> slice = findChats(userId, cursorId, size);

        List<ChatResponse> chats = slice.getContent().stream()
                .map(ChatResponse::from)
                .toList();
        Long nextCursor = slice.hasNext() ? chats.get(chats.size() - 1).chatId() : null;

        return new ChatPageResponse(chats, nextCursor, slice.hasNext());
    }

    public void delete(Long userId, Long chatId) {
        int deleted = softDelete(userId, chatId);

        if (deleted == 0) {
            log.atWarn()
                    .addKeyValue("event", DELETE_FAILED_EVENT)
                    .addKeyValue("reason", "CHAT_NOT_FOUND")
                    .addKeyValue("chatId", chatId)
                    .log("Chat deletion rejected because the chat is missing or not owned by the user");
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        log.atInfo()
                .addKeyValue("event", "chat_delete_completed")
                .addKeyValue("chatId", chatId)
                .log("Chat deleted");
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
                        .addKeyValue("event", CREATE_FAILED_EVENT)
                        .addKeyValue("reason", "USER_NOT_FOUND")
                        .addKeyValue("exception_type", exception.getClass().getSimpleName())
                        .log("Chat creation rejected because the user does not exist");
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            throw failure(CREATE_FAILED_EVENT, "DATA_INTEGRITY_VIOLATION", exception, ErrorCode.INTERNAL_ERROR);
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure(CREATE_FAILED_EVENT, "DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure(CREATE_FAILED_EVENT, "DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private Slice<Chat> findChats(Long userId, long cursorId, int size) {
        try {
            return chatRepository.findByUserIdAndDeletedFalseAndIdLessThanOrderByIdDesc(
                    userId,
                    cursorId,
                    PageRequest.of(0, size)
            );
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure(LIST_FAILED_EVENT, "DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure(LIST_FAILED_EVENT, "DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private int softDelete(Long userId, Long chatId) {
        try {
            return chatRepository.softDelete(chatId, userId, LocalDateTime.now());
        } catch (TransientDataAccessException
                 | DataAccessResourceFailureException
                 | CannotCreateTransactionException exception) {
            throw failure(DELETE_FAILED_EVENT, "DATABASE_UNAVAILABLE", exception, ErrorCode.SERVICE_UNAVAILABLE);
        } catch (DataAccessException exception) {
            throw failure(DELETE_FAILED_EVENT, "DATABASE_ERROR", exception, ErrorCode.INTERNAL_ERROR);
        }
    }

    private BusinessException failure(
            String event,
            String reason,
            RuntimeException exception,
            ErrorCode errorCode
    ) {
        log.atError()
                .addKeyValue("event", event)
                .addKeyValue("reason", reason)
                .addKeyValue("exception_type", exception.getClass().getSimpleName())
                .setCause(exception)
                .log("Chat request failed");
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
