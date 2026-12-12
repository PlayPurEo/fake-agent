package com.fakeagent.model.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/** OpenAI Chat Completions 请求体。 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class OpenAiChatRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    private String model;

    private List<Message> messages;

    private boolean stream;

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Message implements Serializable {

        private static final long serialVersionUID = 1L;

        private String role;

        /** 纯文本时为 String；多模态时为 List&lt;ContentPart&gt; */
        private Object content;
    }
}
