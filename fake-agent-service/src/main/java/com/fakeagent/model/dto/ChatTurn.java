package com.fakeagent.model.dto;

import com.fakeagent.model.llm.ImageData;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatTurn implements Serializable {
    private static final long serialVersionUID = 1L;

    private String prompt;
    private ImageData image;
    private String answer;
    private long timestamp;

    /** 本轮生成耗时（秒），随会话持久化，供前端恢复后继续显示 */
    private long durationSeconds;
}
