package com.fakeagent.model.llm;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** OpenAI 多模态 content 数组中的一个片段。 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ContentPart implements Serializable {

    private static final long serialVersionUID = 1L;

    /** "text" 或 "image_url" */
    private String type;

    /** text 片段的文本 */
    private String text;

    /** image_url 片段的图片引用 */
    @JsonProperty("image_url")
    private ImageUrl imageUrl;
}
