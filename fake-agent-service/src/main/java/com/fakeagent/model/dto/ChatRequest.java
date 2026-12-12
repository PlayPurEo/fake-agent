package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import com.fakeagent.model.llm.ImageData;

import java.io.Serializable;

/**
 * 对外暴露的对话入参。
 *
 * <p>当前仅包含 prompt；后续需要场景切换时，建议作为请求头或独立参数传入，
 * 保持该对象只承载对话内容。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    private String prompt;

    /** 可选：附带的一张图片 */
    private ImageData image;
}
