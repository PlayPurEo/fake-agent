package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 纯单轮调用的入参：把拼好的提示词放入 system message，不读写会话历史。
 *
 * <p>profileName 可选，为空时使用 llm.default-profile。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SingleChatRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 放入 system message 的完整提示词 */
    private String systemPrompt;

    /** 可选场景配置名，为空时使用默认场景 */
    private String profileName;
}
