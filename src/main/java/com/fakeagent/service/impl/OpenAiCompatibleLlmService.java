package com.fakeagent.service.impl;

import com.fakeagent.config.LlmProperties;
import com.fakeagent.model.llm.LlmChunk;
import com.fakeagent.model.llm.OpenAiChatRequest;
import com.fakeagent.service.LlmService;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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

    private final WebClient.Builder webClientBuilder;
    private final LlmProperties properties;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleLlmService(WebClient.Builder webClientBuilder,
                                      LlmProperties properties,
                                      ObjectMapper objectMapper) {
        this.webClientBuilder = webClientBuilder;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public Flux<LlmChunk> streamChat(String prompt) {
        return streamChat(prompt, properties.getDefaultProfile());
    }

    @Override
    public Flux<LlmChunk> streamChat(String prompt, String profileName) {
        LlmProperties.Profile profile = properties.requireProfile(profileName);
        String uri = trimTrailingSlash(profile.getBaseUrl()) + "/chat/completions";

        OpenAiChatRequest request = new OpenAiChatRequest(
                profile.getModelName(),
                List.of(new OpenAiChatRequest.Message("user", prompt)),
                true);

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
                return Flux.just(new LlmChunk("message", content.asText()));
            }

            JsonNode reasoning = delta.path("reasoning_content");
            if (!reasoning.isMissingNode() && !reasoning.isNull() && !reasoning.asText().isEmpty()) {
                return Flux.just(new LlmChunk("reasoning", reasoning.asText()));
            }
            return Flux.empty();
        } catch (JacksonException e) {
            return Flux.error(new IllegalStateException("Invalid LLM SSE payload: " + data, e));
        }
    }

    private String trimTrailingSlash(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
