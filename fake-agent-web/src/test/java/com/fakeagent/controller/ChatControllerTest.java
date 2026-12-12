package com.fakeagent.controller;

import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.llm.ImageData;
import com.fakeagent.service.LlmService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatControllerTest {

    private LlmService llmService;
    private ChatController controller;

    @BeforeEach
    void setUp() {
        controller = new ChatController();
        llmService = mock(LlmService.class);
        ReflectionTestUtils.setField(controller, "llmService", llmService);
    }

    @Test
    void rejectsUnsupportedMediaType() {
        ChatRequest request = ChatRequest.builder()
                .prompt("描述")
                .image(ImageData.builder().data("AAA").mediaType("image/bmp").build())
                .build();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.stream(request).blockFirst());

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verify(llmService, never()).streamChat(any(ChatRequest.class));
    }

    @Test
    void acceptsListedMediaTypes() {
        assertTrue(ChatController.ALLOWED_MEDIA_TYPES.contains("image/png"));
        assertTrue(ChatController.ALLOWED_MEDIA_TYPES.contains("image/jpeg"));
        assertTrue(ChatController.ALLOWED_MEDIA_TYPES.contains("image/jpg"));
        assertTrue(ChatController.ALLOWED_MEDIA_TYPES.contains("image/webp"));
        assertTrue(ChatController.ALLOWED_MEDIA_TYPES.contains("image/gif"));
    }

    @Test
    void noImagePassesThroughToService() {
        ChatRequest request = ChatRequest.builder().prompt("你好").build();
        when(llmService.streamChat(any(ChatRequest.class))).thenReturn(Flux.empty());

        controller.stream(request).blockLast();

        verify(llmService).streamChat(request);
    }

    @Test
    void imageOnlyRequestPassesThrough() {
        ChatRequest request = ChatRequest.builder()
                .prompt("")
                .image(ImageData.builder().data("AAA").mediaType("image/png").build())
                .build();
        when(llmService.streamChat(any(ChatRequest.class))).thenReturn(Flux.empty());

        controller.stream(request).blockLast();

        verify(llmService).streamChat(request);
    }

    @Test
    void emptyPromptAndNoImageIsRejected() {
        ChatRequest request = ChatRequest.builder().prompt("").build();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.stream(request).blockFirst());

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }
}
