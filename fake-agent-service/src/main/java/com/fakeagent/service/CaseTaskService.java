package com.fakeagent.service;

import com.fakeagent.model.dto.CaseTaskRequest;
import com.fakeagent.model.llm.LlmChunk;
import reactor.core.publisher.Flux;

/** 用例场景编排层：负责加载 skill 提示词并调用大模型，Controller 不直接参与这两步。 */
public interface CaseTaskService {

    /** 用例评审：拼好评审提示词后流式调用大模型。 */
    Flux<LlmChunk> review(CaseTaskRequest request);

    /** 补充用例：拼好补充提示词后流式调用大模型。 */
    Flux<LlmChunk> supplement(CaseTaskRequest request);
}
