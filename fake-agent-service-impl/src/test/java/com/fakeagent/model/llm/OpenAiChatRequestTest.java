package com.fakeagent.model.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 content 的两种形态能按 OpenAI 协议正确序列化。 */
class OpenAiChatRequestTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void textContentSerializesAsString() throws Exception {
        OpenAiChatRequest.Message message = OpenAiChatRequest.Message.builder()
                .role("user")
                .content("纯文本")
                .build();

        String json = objectMapper.writeValueAsString(message);

        assertTrue(json.contains("\"content\":\"纯文本\""), json);
    }

    @Test
    void multimodalContentSerializesAsOpenAiParts() throws Exception {
        ContentPart textPart = ContentPart.builder()
                .type("text")
                .text("描述图片")
                .build();
        ContentPart imagePart = ContentPart.builder()
                .type("image_url")
                .imageUrl(ImageUrl.builder().url("data:image/png;base64,AAA").build())
                .build();
        OpenAiChatRequest.Message message = OpenAiChatRequest.Message.builder()
                .role("user")
                .content(List.of(textPart, imagePart))
                .build();

        String json = objectMapper.writeValueAsString(message);

        assertTrue(json.contains("\"type\":\"image_url\""), json);
        assertTrue(json.contains("\"image_url\":{\"url\":\"data:image/png;base64,AAA\"}"), json);
        assertTrue(json.contains("\"type\":\"text\""), json);
        assertFalse(json.contains("\"imageUrl\""), "字段名必须是 image_url 而非 imageUrl：" + json);
        assertFalse(json.contains("null"), "空字段不应进入 payload：" + json);
    }

    @Test
    void imageDataCarriesBase64AndMediaType() {
        ImageData image = ImageData.builder()
                .data("AAA")
                .mediaType("image/png")
                .build();
        assertEquals("AAA", image.getData());
        assertEquals("image/png", image.getMediaType());
    }
}
