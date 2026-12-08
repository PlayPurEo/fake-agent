package com.fakeagent.service.impl;

import com.fakeagent.config.LlmProperties;
import com.fakeagent.model.llm.LlmChunk;
import com.fakeagent.model.llm.OpenAiChatRequest;
import com.fakeagent.service.LlmService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 通过 OpenAI Chat Completions 协议调用大模型（Strata 的 /v1 端点即走此协议）。
 *
 * <p>上游返回 text/event-stream。每个 SSE data 中：
 * <ul>
 *   <li>choices[0].delta.content 是正式回答，标记为 message；</li>
 *   <li>choices[0].delta.reasoning_content 是思考过程（Strata 开启 thinking 时会有），标记为 reasoning。</li>
 * </ul>
 */
@Service
public class OpenAiCompatibleLlmService implements LlmService {

    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private WebClient.Builder webClientBuilder;

    @Autowired
    private LlmProperties properties;

    @Autowired
    private ObjectMapper objectMapper;

    @Override
    public Flux<LlmChunk> streamChat(String prompt) {
        return streamChat(prompt, properties.getDefaultProfile());
    }

    @Override
    public Flux<LlmChunk> streamChat(String prompt, String profileName) {
        List<OpenAiChatRequest.Message> messages = List.of(
                OpenAiChatRequest.Message.builder().role("user").content(prompt).build());
        return stream(messages, profileName);
    }

    @Override
    public Flux<LlmChunk> streamChatWithSystem(String systemPrompt) {
        return streamChatWithSystem(systemPrompt, properties.getDefaultProfile());
    }

    @Override
    public Flux<LlmChunk> streamChatWithSystem(String systemPrompt, String profileName) {
        List<OpenAiChatRequest.Message> messages = List.of(
                OpenAiChatRequest.Message.builder().role("system").content(systemPrompt).build(),
                OpenAiChatRequest.Message.builder().role("user").content("").build());
        return stream(messages, profileName);
    }

    private Flux<LlmChunk> stream(List<OpenAiChatRequest.Message> messages, String profileName) {
        LlmProperties.Profile profile = properties.requireProfile(profileName);
        String uri = trimTrailingSlash(profile.getBaseUrl()) + "/chat/completions";

        OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(profile.getModelName())
                .messages(messages)
                .stream(true)
                .build();

        return webClientBuilder.build()
                .post()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + profile.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(request)
                .retrieve()
                .bodyToFlux(SSE_TYPE)
                .concatMap(this::extractChunk);
    }

    private Flux<LlmChunk> extractChunk(ServerSentEvent<String> event) {
        String data = event.data();
        if (data == null || data.isBlank() || "[DONE]".equals(data.trim())) {
            return Flux.empty();
        }
        try {
            JsonNode delta = objectMapper.readTree(data).path("choices").path(0).path("delta");

            JsonNode content = delta.path("content");
            if (!content.isMissingNode() && !content.isNull() && !content.asText().isEmpty()) {
                return Flux.just(LlmChunk.builder().type("message").text(content.asText()).build());
            }

            JsonNode reasoning = delta.path("reasoning_content");
            if (!reasoning.isMissingNode() && !reasoning.isNull() && !reasoning.asText().isEmpty()) {
                return Flux.just(LlmChunk.builder().type("reasoning").text(reasoning.asText()).build());
            }
            return Flux.empty();
        } catch (JsonProcessingException e) {
            return Flux.error(new IllegalStateException("Invalid LLM SSE payload: " + data, e));
        }
    }

    private String trimTrailingSlash(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
