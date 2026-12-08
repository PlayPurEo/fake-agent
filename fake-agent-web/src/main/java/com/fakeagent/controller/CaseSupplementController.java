package com.fakeagent.controller;

import com.fakeagent.model.dto.CaseTaskRequest;
import com.fakeagent.model.llm.LlmChunk;
import com.fakeagent.service.CaseTaskService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 补充用例接口：校验入参并把场景编排交给 CaseTaskService。 */
@RestController
@RequestMapping("/api/case-supplement")
public class CaseSupplementController {

    @Autowired
    private CaseTaskService caseTaskService;

    @PostMapping(value = "/stream",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> supplement(@RequestBody CaseTaskRequest request) {
        if (request == null || request.getReviewResult() == null || request.getReviewResult().isBlank()) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "reviewResult must not be blank"));
        }

        return caseTaskService.supplement(request)
                .map(this::toEvent)
                .concatWith(Mono.just(ServerSentEvent.<String>builder("[DONE]").event("done").build()));
    }

    private ServerSentEvent<String> toEvent(LlmChunk chunk) {
        return ServerSentEvent.<String>builder(chunk.getText()).event(chunk.getType()).build();
    }
}
