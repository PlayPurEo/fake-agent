package com.fakeagent.model.dto;

/**
 * 对外暴露的对话入参。
 *
 * <p>当前仅包含 prompt；后续需要场景切换时，建议作为请求头或独立参数传入，
 * 保持该对象只承载对话内容。
 */
public record ChatRequest(String prompt) {
}
