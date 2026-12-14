package com.fakeagent.service.impl;

import com.fakeagent.config.AuthContext;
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
import reactor.core.scheduler.Schedulers;
import reactor.util.context.Context;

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

    private static final Context U1 = AuthContext.withUser("u1", "alice", List.of("USER"));

    private static final Context U2 = AuthContext.withUser("u2", "bob", List.of("USER"));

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
                .contextWrite(U1).blockLast();
        first.streamTurn(request(UUID.randomUUID(), "另一会话"), history -> {
            assertTrue(history.isEmpty());
            return Flux.just(answer("收到"));
        }).contextWrite(U1).blockLast();

        ChatSessionServiceImpl restarted = open();
        restarted.streamTurn(request(id, "我叫什么？"), history -> {
            assertEquals(List.of("user", "assistant"), history.stream()
                    .map(OpenAiChatRequest.Message::getRole).collect(Collectors.toList()));
            assertEquals("我的名字是小林", history.get(0).getContent());
            assertEquals("你好，小林", history.get(1).getContent());
            return Flux.just(answer("小林"));
        }).contextWrite(U1).blockLast();

        ChatSession stored = restarted.find(id).contextWrite(U1).block();
        assertEquals(2, stored.getTurns().size());
        assertEquals("小林", stored.getTurns().get(1).getAnswer());
        assertTrue(stored.getTurns().get(0).getDurationSeconds() >= 0,
                "耗时应随会话持久化，重启后仍可读取");
        assertEquals("我的名字是小林", stored.getSummary().getTitle());
        assertEquals(id, restarted.list().contextWrite(U1).block().get(0).getSessionId());
    }

    @Test
    void failureAndCancellationDiscardPartialTurnsAndReleaseTheSession() throws Exception {
        ChatSessionServiceImpl service = open();
        ChatRequest request = request(UUID.randomUUID(), "取消这一轮");
        CountDownLatch started = new CountDownLatch(1);
        Disposable pending = service.streamTurn(request, history -> Flux.just(answer("未完成"))
                .concatWith(Flux.never())).contextWrite(U1).subscribe(chunk -> started.countDown());
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
                    () -> service.streamTurn(request, history -> Flux.just(answer("重入")))
                            .contextWrite(U1).blockLast());
            assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        } finally {
            pending.dispose();
        }
        assertThrows(IllegalStateException.class, () -> service.streamTurn(request, history ->
                Flux.just(answer("部分")).concatWith(Flux.error(new IllegalStateException("中断"))))
                .contextWrite(U1).blockLast());
        assertTrue(open().list().contextWrite(U1).block().isEmpty());
        service.streamTurn(request, history -> Flux.just(answer("完整")))
                .contextWrite(U1).blockLast();
        assertEquals(1, open().find(request.getSessionId()).contextWrite(U1).block().getTurns().size());
    }

    @Test
    void deletesSessionAndKeepsOthersAfterRestart() throws IOException {
        ChatSessionServiceImpl service = open();
        UUID keep = UUID.randomUUID();
        UUID remove = UUID.randomUUID();
        service.streamTurn(request(keep, "保留这个"), history -> Flux.just(answer("收到")))
                .contextWrite(U1).blockLast();
        service.streamTurn(request(remove, "删掉这个"), history -> Flux.just(answer("收到")))
                .contextWrite(U1).blockLast();
        assertEquals(2, open().list().contextWrite(U1).block().size());

        service.delete(remove).contextWrite(U1).block();

        assertEquals(List.of(keep), open().list().contextWrite(U1).block().stream()
                .map(SessionSummary::getSessionId).collect(Collectors.toList()));
        assertEquals(1, open().list().contextWrite(U1).block().size());
    }

    @Test
    void listsAllHundredSummariesAfterRestart() throws IOException {
        ChatSessionServiceImpl service = open();
        for (int index = 0; index < 100; index++) {
            service.streamTurn(request(UUID.randomUUID(), "会话 " + index),
                    history -> Flux.just(answer("回答"))).contextWrite(U1).blockLast();
        }
        assertEquals(100, open().list().contextWrite(U1).block().size());
    }

    @Test
    void anotherUserGetsNotFoundAndEmptyList() throws IOException {
        ChatSessionServiceImpl service = open();
        UUID id = UUID.randomUUID();
        service.streamTurn(request(id, "alice 的会话"), history -> Flux.just(answer("收到")))
                .contextWrite(U1).blockLast();

        ResponseStatusException notFound = assertThrows(ResponseStatusException.class,
                () -> service.find(id).contextWrite(U2).block());
        assertEquals(HttpStatus.NOT_FOUND, notFound.getStatus());
        assertTrue(service.list().contextWrite(U2).block().isEmpty());
    }

    @Test
    void sameSessionIdDoesNotBlockAcrossUsers() throws Exception {
        ChatSessionServiceImpl service = open();
        UUID id = UUID.randomUUID();
        ChatRequest u1Request = request(id, "alice 的第一轮");
        ChatRequest u2Request = request(id, "bob 的第一轮");
        CountDownLatch u1Generating = new CountDownLatch(1);
        CountDownLatch releaseU1 = new CountDownLatch(1);
        CountDownLatch u1Committed = new CountDownLatch(1);

        Disposable u1 = service.streamTurn(u1Request, history -> {
            u1Generating.countDown();
            return Flux.defer(() -> {
                try {
                    assertTrue(releaseU1.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return Flux.just(answer("alice 的回答"));
            });
        }).contextWrite(U1)
                .doFinally(signal -> u1Committed.countDown())
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe();
        try {
            assertTrue(u1Generating.await(5, TimeUnit.SECONDS));
            // u1 仍持有锁时，u2 用同一 ID 应能正常生成、commit 落盘，不报 409
            service.streamTurn(u2Request, history -> Flux.just(answer("bob 的回答")))
                    .contextWrite(U2).blockLast();
            releaseU1.countDown();
            assertTrue(u1Committed.await(5, TimeUnit.SECONDS));
        } finally {
            releaseU1.countDown();
            u1.dispose();
        }

        assertOwnSession(service.list().contextWrite(U1).block(), id, "alice 的第一轮");
        assertOwnSession(service.list().contextWrite(U2).block(), id, "bob 的第一轮");
        assertEquals("alice 的回答", service.find(id).contextWrite(U1).block()
                .getTurns().get(0).getAnswer());
        assertEquals("bob 的回答", service.find(id).contextWrite(U2).block()
                .getTurns().get(0).getAnswer());
        assertOwnSession(open().list().contextWrite(U1).block(), id, "alice 的第一轮");
        assertOwnSession(open().list().contextWrite(U2).block(), id, "bob 的第一轮");
    }

    /** 断言列表中含且仅含本用户同 ID 的会话摘要。 */
    private void assertOwnSession(List<SessionSummary> summaries, UUID id, String title) {
        assertEquals(1, summaries.size());
        assertEquals(id, summaries.get(0).getSessionId());
        assertEquals(title, summaries.get(0).getTitle());
    }
}
