package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import com.fakeagent.model.llm.ImageData;

import java.io.Serializable;
import java.util.UUID;

/**
 * 对外暴露的对话入参。
 *
 * sessionId 可选，缺省时不读写会话历史（单轮）；profileName 为空时使用默认场景。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    private UUID sessionId;
    private String prompt;

    /** 可选：附带的一张图片 */
    private ImageData image;

    /** 可选场景配置名，为空时使用 llm.default-profile */
    private String profileName;
}
