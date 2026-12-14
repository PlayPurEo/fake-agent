package com.fakeagent.controller;

import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.SessionSummary;
import com.fakeagent.service.ChatSessionService;
import com.fakeagent.model.llm.ImageData;
import com.fakeagent.service.LlmService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Set;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    @Autowired
    private LlmService llmService;

    @Autowired
    private ChatSessionService sessions;

    /**
     * 列出当前用户的会话摘要，仅当前用户会话。
     *
     * <p>身份由 Service 层从 Reactor Context 读取，未登录以 {@code 401 UNAUTHORIZED} 终止；
     * 归属不匹配的会话不出现在结果中；没有会话时返回空列表。
     *
     * @return 当前用户的会话摘要列表
     */
    @GetMapping("/sessions")
    public Mono<List<SessionSummary>> sessions() {
        return sessions.list();
    }

    /**
     * 按 ID 读取当前用户的完整会话，仅当前用户会话，查不到或归属不匹配时 {@code 404 NOT_FOUND}。
     *
     * @param id 会话 ID
     * @return 会话内容；仅在当前用户目录中查找
     */
    @GetMapping("/sessions/{id}")
    public Mono<ChatSession> session(@PathVariable UUID id) {
        return sessions.find(id);
    }

    /**
     * 删除当前用户的会话，仅当前用户会话，查不到或归属不匹配时视为不存在（幂等）；
     * 正在生成回答时返回 {@code 409 CONFLICT}。
     *
     * @param id 会话 ID
     * @return 删除完成时结束的空 {@code Mono}
     */
    @DeleteMapping("/sessions/{id}")
    public Mono<Void> deleteSession(@PathVariable UUID id) {
        return sessions.delete(id);
    }

    /**
     * 流式对话接口，仅当前用户会话：历史只从本用户会话拼，回答只写入本用户目录，
     * 查不到归属不匹配的会话以 {@code 404 NOT_FOUND} 处理。
     *
     * <p>curl -N -X POST http://localhost:8080/api/chat/stream \
     *   -H 'Content-Type: application/json' -d '{"prompt":"你好"}'
     */
    @PostMapping(value = "/stream",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        ImageData image = request == null ? null : request.getImage();
        boolean hasPrompt = request != null && request.getPrompt() != null && !request.getPrompt().isBlank();
        boolean hasImage = image != null && image.getData() != null && !image.getData().isBlank();
        if (!hasPrompt && !hasImage) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "prompt or image must be provided"));
        }
        if (hasImage && !ALLOWED_MEDIA_TYPES.contains(image.getMediaType())) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported image media type"));
        }
        return llmService.streamChat(request)
                .map(chunk -> ServerSentEvent.builder(chunk.getText()).event(chunk.getType()).build())
                .concatWith(Mono.just(ServerSentEvent.builder("[DONE]").event("done").build()));
    }

    /** 允许的图片媒体类型白名单。 */
    static final Set<String> ALLOWED_MEDIA_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/png", "image/webp", "image/gif");
}
