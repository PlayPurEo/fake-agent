package com.fakeagent.service;

import com.fakeagent.model.llm.LlmChunk;
import reactor.core.publisher.Flux;

/**
 * 大模型调用统一入口。 Controller 只依赖该接口，不关心底层是 Strata 还是其它 OpenAI 兼容服务。
 */
public interface LlmService {

    /** 使用 application.yml 中 llm.default-profile 指定的配置进行流式对话。 */
    Flux<LlmChunk> streamChat(String prompt);

    /** 指定场景配置进行流式对话，供后续不同业务场景调用。 */
    Flux<LlmChunk> streamChat(String prompt, String profileName);
}
