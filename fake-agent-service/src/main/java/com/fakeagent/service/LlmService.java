package com.fakeagent.service;

import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.llm.LlmChunk;
import reactor.core.publisher.Flux;

/**
 * 大模型调用统一入口。 Controller 只依赖该接口，不关心底层是 Strata 还是其它 OpenAI 兼容服务。
 */
public interface LlmService {

    /** 使用 application.yml 中 llm.default-profile 指定的配置进行流式对话。 */
    Flux<LlmChunk> streamChat(String prompt);

    /** 按对话请求流式输出，支持可选图片；无图时等价于纯文本对话。 */
    Flux<LlmChunk> streamChat(ChatRequest request);

    /** 指定场景配置进行流式对话，供后续不同业务场景调用。 */
    Flux<LlmChunk> streamChat(String prompt, String profileName);

    /** 将拼接好的提示词放入 system message，user message 传空字符串。 */
    Flux<LlmChunk> streamChatWithSystem(String systemPrompt);

    /** 指定场景配置，将拼接好的提示词放入 system message。 */
    Flux<LlmChunk> streamChatWithSystem(String systemPrompt, String profileName);
}
