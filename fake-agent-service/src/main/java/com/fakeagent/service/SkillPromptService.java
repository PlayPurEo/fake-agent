package com.fakeagent.service;

import com.fakeagent.model.dto.CaseTaskRequest;

/** 伪 skill 加载器：读取 skill 的 reference 模板并填充占位符。 */
public interface SkillPromptService {

    /** 加载用例评审提示词，依次填充用例内容和参考需求。 */
    String loadReviewPrompt(CaseTaskRequest request);

    /** 加载补充用例提示词，填充评审结论。 */
    String loadSupplementPrompt(CaseTaskRequest request);
}
