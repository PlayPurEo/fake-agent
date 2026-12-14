package com.fakeagent.service;

import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.SessionSummary;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

public interface ChatSessionService {
    List<SessionSummary> list();
    Mono<ChatSession> find(UUID id);
    void delete(UUID id);
}
