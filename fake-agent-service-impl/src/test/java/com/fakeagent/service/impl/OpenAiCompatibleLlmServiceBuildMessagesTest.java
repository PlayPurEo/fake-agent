package com.fakeagent.service.impl;

import com.fakeagent.model.llm.ContentPart;
import com.fakeagent.model.llm.ImageData;
import com.fakeagent.model.llm.ImageUrl;
import com.fakeagent.model.llm.OpenAiChatRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证按 prompt + 可选图片组装 OpenAI user message 的行为。 */
class OpenAiCompatibleLlmServiceBuildMessagesTest {

    private final OpenAiCompatibleLlmService service = new OpenAiCompatibleLlmService();

    @Test
    void noImageProducesPlainTextContent() {
        List<OpenAiChatRequest.Message> messages = service.buildMessages("你好", null);

        assertEquals(1, messages.size());
        assertEquals("user", messages.get(0).getRole());
        assertEquals("你好", messages.get(0).getContent());
    }

    @Test
    void withImageProducesMultimodalContent() {
        ImageData image = ImageData.builder()
                .data("AAA")
                .mediaType("image/png")
                .build();

        List<OpenAiChatRequest.Message> messages = service.buildMessages("描述图片", image);

        assertEquals(1, messages.size());
        Object content = messages.get(0).getContent();
        assertTrue(content instanceof List, "有图时 content 应为列表");
        @SuppressWarnings("unchecked")
        List<ContentPart> parts = (List<ContentPart>) content;
        assertEquals(2, parts.size());
        assertEquals("text", parts.get(0).getType());
        assertEquals("描述图片", parts.get(0).getText());
        assertEquals("image_url", parts.get(1).getType());
        assertEquals("data:image/png;base64,AAA", parts.get(1).getImageUrl().getUrl());
    }

    @Test
    void imageUrlUsesProvidedMediaType() {
        ImageData image = ImageData.builder()
                .data("BBB")
                .mediaType("image/jpeg")
                .build();

        List<OpenAiChatRequest.Message> messages = service.buildMessages("x", image);
        @SuppressWarnings("unchecked")
        List<ContentPart> parts = (List<ContentPart>) messages.get(0).getContent();

        assertEquals("data:image/jpeg;base64,BBB", parts.get(1).getImageUrl().getUrl());
    }

    @Test
    void jpgAliasIsNormalizedToJpegInDataUri() {
        ImageData image = ImageData.builder()
                .data("CCC")
                .mediaType("image/jpg")
                .build();

        List<OpenAiChatRequest.Message> messages = service.buildMessages("x", image);
        @SuppressWarnings("unchecked")
        List<ContentPart> parts = (List<ContentPart>) messages.get(0).getContent();

        assertEquals("data:image/jpeg;base64,CCC", parts.get(1).getImageUrl().getUrl());
    }
}
