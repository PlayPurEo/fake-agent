package com.fakeagent.model.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 对话请求里附带的一张图片：base64 数据与媒体类型。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ImageData implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 纯 base64 字符串，不含 data: 前缀 */
    private String data;

    /** 图片媒体类型，如 image/png */
    private String mediaType;
}
