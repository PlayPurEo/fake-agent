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
 * sessionId 可选，缺省时使用单轮对话。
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
}
