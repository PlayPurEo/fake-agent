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

        /**
         * 消息内容，Jackson 按实际类型序列化成 OpenAI 协议的两种形态：
         *
         * <p>纯文本（无图）时是 String：
         * <pre>{@code
         * "content": "这张图片是什么颜色？"
         * }</pre>
         *
         * <p>带图片时是 {@code List<ContentPart>}，依次是 text 与 image_url 两个 part：
         * <pre>{@code
         * "content": [
         *   { "type": "text", "text": "这张图片是什么颜色？" },
         *   { "type": "image_url", "image_url": { "url": "data:image/png;base64,AAA" } }
         * ]
         * }</pre>
         *
         * <p>由 {@code buildMessages(String, ImageData)} 构造；历史轮次的图片不回传模型，
         * 只以 "[图片] " 作为文本占位。
         */
        private Object content;
    }
}
