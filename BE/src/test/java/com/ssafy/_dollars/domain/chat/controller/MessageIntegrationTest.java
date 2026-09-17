package com.ssafy._dollars.domain.chat.controller;

import com.jayway.jsonpath.JsonPath;
import com.ssafy._dollars.domain.auth.jwt.JwtProvider;
import com.ssafy._dollars.domain.chat.entity.Chat;
import com.ssafy._dollars.domain.chat.entity.Message;
import com.ssafy._dollars.domain.chat.entity.MessageRole;
import com.ssafy._dollars.domain.chat.repository.ChatRepository;
import com.ssafy._dollars.domain.chat.repository.MessageRepository;
import com.ssafy._dollars.domain.user.entity.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class MessageIntegrationTest {

    private static final Long ME = 1L;
    private static final Long OTHER = 2L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ChatRepository chatRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private JwtProvider jwtProvider;

    @AfterEach
    void cleanUp() {
        messageRepository.deleteAll();
        chatRepository.deleteAll();
    }

    @Test
    @DisplayName("내 방에 메시지를 보내면 202 와 저장된 사용자 메시지를 준다")
    void sendsMessageToOwnChat() throws Exception {
        Chat chat = saveChat(ME, false);

        mockMvc.perform(post("/api/v1/chats/" + chat.getId() + "/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"삼성전자 분석해줘\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.chatId").value(chat.getId()))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.content").value("삼성전자 분석해줘"))
                .andExpect(jsonPath("$.data.messageId").isNumber())
                .andExpect(jsonPath("$.data.createdAt").exists());

        assertThat(messageRepository.findAll()).hasSize(1);
    }

    @Test
    @DisplayName("남의 방에는 메시지를 보낼 수 없고 404 를 주며 저장되지 않는다")
    void cannotSendToOtherUsersChat() throws Exception {
        Chat others = saveChat(OTHER, false);

        mockMvc.perform(post("/api/v1/chats/" + others.getId() + "/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"침입\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"));

        assertThat(messageRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("삭제된 방이나 없는 방에는 404 를 준다")
    void cannotSendToDeletedOrMissingChat() throws Exception {
        Chat deleted = saveChat(ME, true);

        mockMvc.perform(post("/api/v1/chats/" + deleted.getId() + "/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"안녕\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/chats/999999/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"안녕\"}"))
                .andExpect(status().isNotFound());

        assertThat(messageRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("빈 내용이나 4000자를 넘는 내용은 400 INVALID_INPUT 이다")
    void rejectsBlankOrTooLongContent() throws Exception {
        Chat chat = saveChat(ME, false);
        String url = "/api/v1/chats/" + chat.getId() + "/messages";

        for (String body : List.of("{\"content\":\"\"}", "{\"content\":\"   \"}", "{}",
                "{\"content\":\"" + "가".repeat(4001) + "\"}")) {
            mockMvc.perform(post(url)
                            .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }

        mockMvc.perform(post(url)
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + "가".repeat(4000) + "\"}"))
                .andExpect(status().isAccepted());

        assertThat(messageRepository.findAll()).hasSize(1);
    }

    @Test
    @DisplayName("토큰이 없으면 401 이고 chatId 가 숫자가 아니면 400 이다")
    void rejectsUnauthenticatedAndInvalidPath() throws Exception {
        Chat chat = saveChat(ME, false);

        mockMvc.perform(post("/api/v1/chats/" + chat.getId() + "/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"안녕\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/chats/abc/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"안녕\"}"))
                .andExpect(status().isBadRequest());

        assertThat(messageRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("커서로 과거 대화를 거슬러 올라가면 전체 대화를 순서대로 중복 없이 받는다")
    void pagesBackThroughConversationInOrder() throws Exception {
        Chat chat = saveChat(ME, false);
        for (int i = 1; i <= 5; i++) {
            saveMessage(chat.getId(), i % 2 == 1 ? MessageRole.USER : MessageRole.ASSISTANT, "메시지 " + i);
        }

        List<List<String>> pages = new ArrayList<>();
        Long cursor = null;

        do {
            String url = "/api/v1/chats/" + chat.getId() + "/messages?size=2"
                    + (cursor == null ? "" : "&cursor=" + cursor);
            String body = mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(ME)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            pages.add(JsonPath.read(body, "$.data.messages[*].content"));
            Number next = JsonPath.read(body, "$.data.nextCursor");
            cursor = next == null ? null : next.longValue();
        } while (cursor != null);

        assertThat(pages).containsExactly(
                List.of("메시지 4", "메시지 5"),
                List.of("메시지 2", "메시지 3"),
                List.of("메시지 1")
        );

        List<String> conversation = new ArrayList<>();
        for (List<String> page : pages) {
            conversation.addAll(0, page);
        }
        assertThat(conversation).containsExactly("메시지 1", "메시지 2", "메시지 3", "메시지 4", "메시지 5");
    }

    @Test
    @DisplayName("남의 방 대화는 조회할 수 없고 404 를 준다")
    void cannotListOtherUsersChat() throws Exception {
        Chat others = saveChat(OTHER, false);
        saveMessage(others.getId(), MessageRole.USER, "남의 비밀 대화");

        mockMvc.perform(get("/api/v1/chats/" + others.getId() + "/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("대화가 없으면 빈 목록과 hasNext=false 를 준다")
    void emptyConversation() throws Exception {
        Chat chat = saveChat(ME, false);

        mockMvc.perform(get("/api/v1/chats/" + chat.getId() + "/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ME)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.messages", hasSize(0)))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    private String bearer(Long userId) {
        return "Bearer " + jwtProvider.createAccessToken(userId, Role.USER);
    }

    private Chat saveChat(Long userId, boolean deleted) {
        Chat chat = Chat.builder()
                .userId(userId)
                .title("테스트 방")
                .build();
        ReflectionTestUtils.setField(chat, "deleted", deleted);
        return chatRepository.save(chat);
    }

    private void saveMessage(Long chatId, MessageRole role, String content) {
        messageRepository.save(Message.builder()
                .chatId(chatId)
                .role(role)
                .content(content)
                .build());
    }
}
