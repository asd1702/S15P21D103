package com.ssafy._dollars.domain.chat.service;

import com.ssafy._dollars.domain.chat.dto.response.ChatResponse;
import com.ssafy._dollars.domain.chat.entity.Chat;
import com.ssafy._dollars.domain.chat.repository.ChatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChatService {

    static final int TITLE_MAX_LENGTH = 50;
    static final String ELLIPSIS = "…";

    private final ChatRepository chatRepository;

    @Transactional
    public ChatResponse create(Long userId, String message) {
        Chat chat = Chat.builder()
                .userId(userId)
                .title(createTitle(message))
                .build();

        return ChatResponse.from(chatRepository.save(chat));
    }

    static String createTitle(String message) {
        String stripped = message.strip();

        if (stripped.codePointCount(0, stripped.length()) <= TITLE_MAX_LENGTH) {
            return stripped;
        }

        int end = stripped.offsetByCodePoints(0, TITLE_MAX_LENGTH - 1);
        return stripped.substring(0, end) + ELLIPSIS;
    }
}
