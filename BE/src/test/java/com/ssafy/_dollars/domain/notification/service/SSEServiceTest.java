package com.ssafy._dollars.domain.notification.service;


import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class SSEServiceTest {


    private final List<SseEmitter> created = new ArrayList<>();
    private SseEmitterRegistry registry;

    @BeforeEach
    void setUp(){
        registry = new SseEmitterRegistry(
                () -> {
                    SseEmitter emitter = spy(new SseEmitter(0L));
                    created.add(emitter);
                    return emitter;
                }
        );
    }

    @Test
    @DisplayName(value = "구독하면 connected라는 이벤트가 온다.")
    public void connectedTest() throws IOException {
        registry.subscribe(1L);

        ArgumentCaptor<SseEmitter.SseEventBuilder> captor =
                ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(created.get(0)).send(captor.capture());

        String body = captor.getValue().build().stream()
                .map(d -> d.getData().toString())
                .collect(Collectors.joining());
        assertThat(body).contains("event:connected");
    }

    @Test
    @DisplayName("ActiveCount는 유저 수 만큼 늘어난다.")
    public void ActiveCountTest() throws IOException {
//        given
        Long user1 = 1L;
        Long user2 = 2L;

//        when
        registry.subscribe(user1);
        registry.subscribe(user2);

//        then
        assertThat(registry.activeCount()).isEqualTo(2L);
    }

    @Test
    @DisplayName("연결을 끊어도 유저 수 만큼 ActiveCount가 된다.")
    public void disconnectActiveCountTest(){
//        given
        Long user1 = 1L;
        Long user2 = 2L;

//        when
        registry.subscribe(user1);
        registry.subscribe(user2);

//        then
        assertThat(registry.activeCount()).isEqualTo(2L);
        registry.disconnect(user2);
        assertThat(registry.activeCount()).isEqualTo(1L);
    }


    @Test
    @DisplayName("Send에 유저와 메세지를 넣으면 true를 반환하고 이벤트를 전송한다.")
    public void SendTest() throws IOException {
//        given
        Long user1 = 1L;
        Map<String, Object> resMessage = new HashMap<String, Object>();
        registry.subscribe(1L);
        resMessage.put("resultValue", "이 응답은 테스트 응답입니다.");

//        when
        boolean res = registry.send(user1, "응답 메세지",
                resMessage);

//        then
        assertThat(res).isEqualTo(true);
        verify(created.get(0), times(2)).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    @DisplayName("Send에 eventId를 넣으면 SSE id로 전달한다.")
    public void sendWithEventIdTest() throws IOException {
        registry.subscribe(1L);

        registry.send(1L, "ai-chat-event", "event-123", Map.of("status", "PROCESSING"));

        ArgumentCaptor<SseEmitter.SseEventBuilder> captor =
                ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(created.get(0), times(2)).send(captor.capture());
        assertThat(captor.getAllValues().get(1).build().stream()
                .map(data -> data.getData().toString())
                .collect(Collectors.joining()))
                .contains("id:event-123");
    }
}
