package com.fakeagent.service.impl;

import com.fakeagent.model.dto.CaseTaskRequest;
import com.fakeagent.model.dto.SingleChatRequest;
import com.fakeagent.model.enums.LlmScenario;
import com.fakeagent.model.llm.LlmChunk;
import com.fakeagent.service.CaseTaskService;
import com.fakeagent.service.LlmService;
import com.fakeagent.service.SkillPromptService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/** 用例场景编排实现：先加载 skill 提示词，再交给 LlmService 调用大模型。 */
@Service
public class CaseTaskServiceImpl implements CaseTaskService {

    @Autowired
    private SkillPromptService skillPromptService;

    @Autowired
    private LlmService llmService;

    @Override
    public Flux<LlmChunk> review(CaseTaskRequest request) {
        String systemPrompt = skillPromptService.loadReviewPrompt(request);
        return llmService.streamSingleChat(singleRequest(systemPrompt));
    }

    @Override
    public Flux<LlmChunk> supplement(CaseTaskRequest request) {
        String systemPrompt = skillPromptService.loadSupplementPrompt(request);
        return llmService.streamSingleChat(singleRequest(systemPrompt));
    }

    /** 评审与补充共用同一场景配置，差异只在 skill 提示词。 */
    private SingleChatRequest singleRequest(String systemPrompt) {
        return SingleChatRequest.builder()
                .systemPrompt(systemPrompt)
                .profileName(LlmScenario.CASE_REVIEW.getProfileName())
                .build();
    }
}
