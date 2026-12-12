package com.fakeagent.service;

import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.dto.SingleChatRequest;
import com.fakeagent.model.llm.LlmChunk;
import reactor.core.publisher.Flux;

/**
 * 大模型调用统一入口。 Controller 只依赖该接口，不关心底层是 Strata 还是其它 OpenAI 兼容服务。
 */
public interface LlmService {

    /**
     * 多轮流式对话：按 sessionId 载入历史上下文并追加本轮输入，支持可选图片。
     * profileName 为空时使用 application.yml 中的 llm.default-profile。
     */
    Flux<LlmChunk> streamChat(ChatRequest request);

    /**
     * 纯单轮调用：把提示词放入 system message、user message 传空字符串，不读写会话历史。
     * 供用例评审 / 补充用例等场景使用；profileName 为空时使用默认场景。
     */
    Flux<LlmChunk> streamSingleChat(SingleChatRequest request);
}
