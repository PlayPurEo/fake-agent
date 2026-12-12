package com.fakeagent.service.impl;

import com.fakeagent.config.LlmProperties;
import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.llm.ContentPart;
import com.fakeagent.model.llm.ImageData;
import com.fakeagent.model.llm.ImageUrl;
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
import reactor.core.publisher.Mono;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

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

    @Autowired
    private ChatSessionServiceImpl sessions;

    @Override
    public Flux<LlmChunk> streamChat(String prompt) {
        return streamChat(prompt, properties.getDefaultProfile());
    }

    @Override
    public Flux<LlmChunk> streamChat(ChatRequest request) {
        List<OpenAiChatRequest.Message> current = buildMessages(
                request.getPrompt() == null ? "" : request.getPrompt(), request.getImage());
        String profile = properties.getDefaultProfile();
        if (request.getSessionId() == null) {
            return stream(current, profile);
        }
        return sessions.streamTurn(request, history -> {
            history.addAll(current);
            return stream(history, profile, true);
        });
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

    /**
     * 按 prompt 与可选图片构造单条 user message。
     *
     * <p>无图时 content 是 String，保持纯文本协议；有图时是 text + image_url 两个 part。
     * package-private 便于单测覆盖多模态组装逻辑。
     */
    List<OpenAiChatRequest.Message> buildMessages(String prompt, ImageData image) {
        Object content;
        if (image == null) {
            content = prompt;
        } else {
            ContentPart textPart = ContentPart.builder()
                    .type("text")
                    .text(prompt)
                    .build();
            ContentPart imagePart = ContentPart.builder()
                    .type("image_url")
                    .imageUrl(ImageUrl.builder()
                            .url("data:" + normalizeMediaType(image.getMediaType())
                                    + ";base64," + image.getData())
                            .build())
                    .build();
            content = List.of(textPart, imagePart);
        }
        return List.of(OpenAiChatRequest.Message.builder()
                .role("user")
                .content(content)
                .build());
    }

    /** image/jpg 是常见非标准写法，统一转成标准的 image/jpeg 再拼 data URI。 */
    private String normalizeMediaType(String mediaType) {
        return "image/jpg".equalsIgnoreCase(mediaType) ? "image/jpeg" : mediaType;
    }

    private Flux<LlmChunk> stream(List<OpenAiChatRequest.Message> messages, String profileName) {
        return stream(messages, profileName, false);
    }

    private Flux<LlmChunk> stream(List<OpenAiChatRequest.Message> messages, String profileName,
            boolean requireCompletion) {
        LlmProperties.Profile profile = properties.requireProfile(profileName);
        LlmProperties.Timeouts timeouts = properties.getTimeouts();
        Duration idle = timeouts.getIdle();
        String uri = trimTrailingSlash(profile.getBaseUrl()) + "/chat/completions";

        OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(profile.getModelName())
                .messages(messages)
                .stream(true)
                .build();

        Flux<ServerSentEvent<String>> events = webClientBuilder.build()
                .post()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + profile.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(request)
                .retrieve()
                .bodyToFlux(SSE_TYPE)
                // 首字节与逐帧空闲超时：第一个事件用 response，其后每个事件用 idle 重新计时
                .timeout(Mono.delay(timeouts.getResponse()), ignored -> Mono.delay(idle))
                .onErrorMap(TimeoutException.class, e -> new IllegalStateException(
                        "Upstream LLM stream timed out (no first event within "
                                + timeouts.getResponse() + " or idle gap over "
                                + idle + ")", e));
        if (!requireCompletion) {
            return events.concatMap(this::extractChunk);
        }
        return Flux.defer(() -> {
            AtomicBoolean finished = new AtomicBoolean();
            return events.concatMap(event -> extractChunk(event, finished))
                    .concatWith(Mono.defer(() -> finished.get() ? Mono.empty()
                            : Mono.error(new IllegalStateException("Incomplete upstream chat stream"))));
        });
    }

    private Flux<LlmChunk> extractChunk(ServerSentEvent<String> event) {
        return extractChunk(event, null);
    }

    private Flux<LlmChunk> extractChunk(ServerSentEvent<String> event,
            AtomicBoolean finished) {
        String data = event.data();
        if (finished != null && "[DONE]".equals(data == null ? "" : data.trim())) {
            finished.set(true);
        }
        if (data == null || data.isBlank() || "[DONE]".equals(data.trim())) {
            return Flux.empty();
        }
        try {
            JsonNode choice = objectMapper.readTree(data).path("choices").path(0);
            if (finished != null && choice.hasNonNull("finish_reason")) {
                finished.set(true);
            }
            JsonNode delta = choice.path("delta");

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
