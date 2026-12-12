package com.fakeagent.model.dto;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatSession implements Serializable {
    private static final long serialVersionUID = 1L;

    private SessionSummary summary;
    private List<ChatTurn> turns;
}
