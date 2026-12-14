package com.fakeagent.service.impl;

import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.SessionSummary;
import com.fakeagent.model.llm.LlmChunk;
import com.fakeagent.model.llm.OpenAiChatRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class ChatSessionServiceTest {
    @TempDir
    Path directory;

    private ChatSessionServiceImpl open() throws IOException {
        ChatSessionServiceImpl service = new ChatSessionServiceImpl();
        ReflectionTestUtils.setField(service, "mapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "directory", directory.toString());
        service.initialize();
        return service;
    }

    private ChatRequest request(UUID id, String prompt) {
        return ChatRequest.builder().sessionId(id).prompt(prompt).build();
    }

    private LlmChunk answer(String text) {
        return LlmChunk.builder().type("message").text(text).build();
    }

    @Test
    void restoresTurnsAndUsesOnlyTheSelectedSessionsHistory() throws IOException {
        ChatSessionServiceImpl first = open();
        UUID id = UUID.randomUUID();
        first.streamTurn(request(id, "我的名字是小林"), history -> Flux.just(
                LlmChunk.builder().type("reasoning").text("思考").build(), answer("你好"), answer("，小林")))
                .blockLast();
        first.streamTurn(request(UUID.randomUUID(), "另一会话"), history -> {
            assertTrue(history.isEmpty());
            return Flux.just(answer("收到"));
        }).blockLast();

        ChatSessionServiceImpl restarted = open();
        restarted.streamTurn(request(id, "我叫什么？"), history -> {
            assertEquals(List.of("user", "assistant"), history.stream()
                    .map(OpenAiChatRequest.Message::getRole).collect(Collectors.toList()));
            assertEquals("我的名字是小林", history.get(0).getContent());
            assertEquals("你好，小林", history.get(1).getContent());
            return Flux.just(answer("小林"));
        }).blockLast();

        ChatSession stored = restarted.find(id).block();
        assertEquals(2, stored.getTurns().size());
        assertEquals("小林", stored.getTurns().get(1).getAnswer());
        assertTrue(stored.getTurns().get(0).getDurationSeconds() >= 0,
                "耗时应随会话持久化，重启后仍可读取");
        assertEquals("我的名字是小林", stored.getSummary().getTitle());
        assertEquals(id, restarted.list().get(0).getSessionId());
    }

    @Test
    void failureAndCancellationDiscardPartialTurnsAndReleaseTheSession() throws Exception {
        ChatSessionServiceImpl service = open();
        ChatRequest request = request(UUID.randomUUID(), "取消这一轮");
        CountDownLatch started = new CountDownLatch(1);
        Disposable pending = service.streamTurn(request, history -> Flux.just(answer("未完成"))
                .concatWith(Flux.never())).subscribe(chunk -> started.countDown());
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
                    () -> service.streamTurn(request, history -> Flux.just(answer("重入"))).blockLast());
            assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        } finally {
            pending.dispose();
        }
        assertThrows(IllegalStateException.class, () -> service.streamTurn(request, history ->
                Flux.just(answer("部分")).concatWith(Flux.error(new IllegalStateException("中断")))).blockLast());
        assertTrue(open().list().isEmpty());
        service.streamTurn(request, history -> Flux.just(answer("完整"))).blockLast();
        assertEquals(1, open().find(request.getSessionId()).block().getTurns().size());
    }

    @Test
    void deletesSessionAndKeepsOthersAfterRestart() throws IOException {
        ChatSessionServiceImpl service = open();
        UUID keep = UUID.randomUUID();
        UUID remove = UUID.randomUUID();
        service.streamTurn(request(keep, "保留这个"), history -> Flux.just(answer("收到"))).blockLast();
        service.streamTurn(request(remove, "删掉这个"), history -> Flux.just(answer("收到"))).blockLast();
        assertEquals(2, open().list().size());

        service.delete(remove);

        assertEquals(List.of(keep), open().list().stream()
                .map(SessionSummary::getSessionId).collect(Collectors.toList()));
        assertEquals(1, open().list().size());
    }

    @Test
    void listsAllHundredSummariesAfterRestart() throws IOException {
        ChatSessionServiceImpl service = open();
        for (int index = 0; index < 100; index++) {
            service.streamTurn(request(UUID.randomUUID(), "会话 " + index),
                    history -> Flux.just(answer("回答"))).blockLast();
        }
        assertEquals(100, open().list().size());
    }
}
