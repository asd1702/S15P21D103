package com.ssafy._dollars.domain.chat.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatServiceTest {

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
}
