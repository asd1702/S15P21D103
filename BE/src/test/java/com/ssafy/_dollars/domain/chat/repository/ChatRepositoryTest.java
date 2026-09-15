package com.ssafy._dollars.domain.chat.repository;

import com.ssafy._dollars.domain.chat.entity.Chat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class ChatRepositoryTest {

    private static final Long ME = 1L;
    private static final Long OTHER = 2L;

    @TestConfiguration
    @EnableJpaAuditing
    static class AuditingConfig {
    }

    @Autowired
    private ChatRepository chatRepository;

    @Test
    @DisplayName("내 방 중 삭제되지 않은 방만 최신순으로 조회한다")
    void returnsOnlyOwnActiveChatsNewestFirst() {
        save(ME, "첫 번째", false);
        save(ME, "두 번째", false);
        save(OTHER, "남의 방", false);
        save(ME, "삭제한 방", true);
        save(ME, "세 번째", false);

        Slice<Chat> slice = chatRepository.findByUserIdAndDeletedFalseAndIdLessThanOrderByIdDesc(
                ME, Long.MAX_VALUE, PageRequest.of(0, 10)
        );

        assertThat(slice.getContent()).extracting(Chat::getTitle)
                .containsExactly("세 번째", "두 번째", "첫 번째");
        assertThat(slice.hasNext()).isFalse();
    }

    @Test
    @DisplayName("커서보다 작은 번호의 방만 조회한다")
    void returnsOnlyChatsOlderThanCursor() {
        save(ME, "1", false);
        save(ME, "2", false);
        Chat third = save(ME, "3", false);
        save(ME, "4", false);

        Slice<Chat> slice = chatRepository.findByUserIdAndDeletedFalseAndIdLessThanOrderByIdDesc(
                ME, third.getId(), PageRequest.of(0, 10)
        );

        assertThat(slice.getContent()).extracting(Chat::getTitle).containsExactly("2", "1");
    }

    @Test
    @DisplayName("size 보다 방이 많으면 size 개만 주고 hasNext=true 이다")
    void hasNextWhenMoreChatsThanSize() {
        save(ME, "1", false);
        save(ME, "2", false);
        save(ME, "3", false);

        Slice<Chat> slice = chatRepository.findByUserIdAndDeletedFalseAndIdLessThanOrderByIdDesc(
                ME, Long.MAX_VALUE, PageRequest.of(0, 2)
        );

        assertThat(slice.getContent()).extracting(Chat::getTitle).containsExactly("3", "2");
        assertThat(slice.hasNext()).isTrue();
    }

    private Chat save(Long userId, String title, boolean deleted) {
        Chat chat = Chat.builder()
                .userId(userId)
                .title(title)
                .build();
        ReflectionTestUtils.setField(chat, "deleted", deleted);
        return chatRepository.save(chat);
    }
}
