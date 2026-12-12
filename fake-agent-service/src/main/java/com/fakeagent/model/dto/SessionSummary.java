package com.fakeagent.model.dto;

import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SessionSummary implements Serializable {
    private static final long serialVersionUID = 1L;

    private UUID sessionId;
    private String title;
    private long updatedAt;
}
