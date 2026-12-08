package com.fakeagent.service.impl;

import com.fakeagent.model.dto.CaseTaskRequest;
import com.fakeagent.service.SkillPromptService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 伪 skill 加载器实现。
 *
 * <p>场景与执行顺序已经固定，这里不做渐进式加载，只读取对应 skill 的 references
 * 下的完整提示词模板，并把其中的 %s 依次替换为入参。
 */
@Service
public class SkillPromptServiceImpl implements SkillPromptService {

    private static final String REVIEW_REFERENCE = "skills/case-review/references/review-rules.md";
    private static final String SUPPLEMENT_REFERENCE = "skills/case-supplement/references/supplementary.md";

    @Override
    public String loadReviewPrompt(CaseTaskRequest request) {
        return fill(read(REVIEW_REFERENCE), request.getCaseContent(), request.getRequirementContent());
    }

    @Override
    public String loadSupplementPrompt(CaseTaskRequest request) {
        return fill(read(SUPPLEMENT_REFERENCE), request.getReviewResult());
    }

    private String read(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        try (InputStream inputStream = resource.getInputStream()) {
            return StreamUtils.copyToString(inputStream, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load skill reference: " + path, e);
        }
    }

    private String fill(String template, String... values) {
        String[] safeValues = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            safeValues[i] = values[i] == null ? "" : values[i];
        }
        return String.format(template, safeValues);
    }
}
