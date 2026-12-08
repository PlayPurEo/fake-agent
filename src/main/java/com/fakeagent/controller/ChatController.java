package com.fakeagent.controller;

import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.service.LlmService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    @Autowired
    private LlmService llmService;

    /**
     * 流式对话接口：curl -N -X POST http://localhost:8080/api/chat/stream \
     *   -H 'Content-Type: application/json' -d '{"prompt":"你好"}'
     */
    @PostMapping(value = "/stream",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        if (request == null || request.getPrompt() == null || request.getPrompt().isBlank()) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "prompt must not be blank"));
        }
        return llmService.streamChat(request.getPrompt())
                .map(chunk -> ServerSentEvent.builder(chunk.getText()).event(chunk.getType()).build())
                .concatWith(Mono.just(ServerSentEvent.builder("[DONE]").event("done").build()));
    }
}
