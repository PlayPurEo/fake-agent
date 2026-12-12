package com.fakeagent.model.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** OpenAI 多模态 content 里的 image_url 对象。 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ImageUrl implements Serializable {

    private static final long serialVersionUID = 1L;

    /** data URI（data:image/png;base64,...）或远程 URL */
    private String url;
}
