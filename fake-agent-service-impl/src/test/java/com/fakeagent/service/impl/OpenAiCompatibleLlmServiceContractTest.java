package com.fakeagent.service.impl;

import com.fakeagent.config.LlmProperties;
import com.fakeagent.model.llm.OpenAiChatRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 验证收敛后两个入口的契约：profileName 回退规则与纯单轮消息结构。 */
class OpenAiCompatibleLlmServiceContractTest {

    private OpenAiCompatibleLlmService service;

    @BeforeEach
    void setUp() {
        service = new OpenAiCompatibleLlmService();
        ReflectionTestUtils.setField(service, "properties",
                LlmProperties.builder().defaultProfile("my-default").build());
    }

    @Test
    void missingProfileNameFallsBackToDefault() {
        assertEquals("my-default", service.resolveProfile(null));
        assertEquals("my-default", service.resolveProfile(""));
        assertEquals("my-default", service.resolveProfile("   "));
    }

    @Test
    void explicitProfileNameIsUsedAsIs() {
        assertEquals("case-review", service.resolveProfile("case-review"));
    }

    @Test
    void singleChatUsesSystemMessageAndEmptyUser() {
        List<OpenAiChatRequest.Message> messages = service.buildSingleMessages("评审规则");

        assertEquals(2, messages.size());
        assertEquals("system", messages.get(0).getRole());
        assertEquals("评审规则", messages.get(0).getContent());
        assertEquals("user", messages.get(1).getRole());
        assertEquals("", messages.get(1).getContent());
    }
}
