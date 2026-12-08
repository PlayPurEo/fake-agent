package com.fakeagent.config;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 大模型调用配置。
 *
 * <p>每个场景一组配置（url / apiKey / modelName），通过
 * {@code llm.profiles.<场景名>} 配置；{@code llm.default-profile} 指定默认场景。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    /** 默认场景名，对应 profiles 中的 key */
    @Builder.Default
    private String defaultProfile = "case-review";

    /** 场景名 -> 该场景的连接参数；Binder 通过 getter 拿到这个 Map 并往里填值 */
    @Builder.Default
    private final Map<String, Profile> profiles = new LinkedHashMap<>();

    public Profile requireProfile(String name) {
        Profile profile = profiles.get(name);
        if (profile == null) {
            throw new IllegalStateException(
                    "No LLM profile named '" + name + "'. Check 'llm.profiles' in application.yml.");
        }
        if (profile.getBaseUrl() == null || profile.getBaseUrl().isBlank()) {
            throw new IllegalStateException("LLM profile '" + name + "' has no base-url.");
        }
        if (profile.getModelName() == null || profile.getModelName().isBlank()) {
            throw new IllegalStateException("LLM profile '" + name + "' has no model-name.");
        }
        return profile;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Profile {

        /** OpenAI 兼容服务的根地址，例如 http://127.0.0.1:18500/v1 */
        private String baseUrl;

        /** API Key，本地模型可填任意占位值 */
        private String apiKey;

        /** 请求体中 model 字段的值 */
        private String modelName;
    }
}
