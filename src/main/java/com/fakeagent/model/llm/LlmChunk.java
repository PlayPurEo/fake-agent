package com.fakeagent.model.llm;

/**
 * 流式输出片段。
 *
 * @param type 片段类型：reasoning（思考过程）或 message（正式回答）
 * @param text 片段文本
 */
public record LlmChunk(String type, String text) {
}
