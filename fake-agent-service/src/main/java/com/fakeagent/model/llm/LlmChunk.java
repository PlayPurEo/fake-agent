package com.fakeagent.model.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** 流式输出片段：type 为 reasoning 或 message，text 为片段文本。 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class LlmChunk implements Serializable {

    private static final long serialVersionUID = 1L;

    private String type;

    private String text;
}
