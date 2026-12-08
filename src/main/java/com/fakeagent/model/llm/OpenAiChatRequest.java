package com.fakeagent.model.llm;

import java.util.List;

/** OpenAI Chat Completions 请求体。 */
public record OpenAiChatRequest(String model, List<Message> messages, boolean stream) {

    public record Message(String role, String content) {
    }
}
