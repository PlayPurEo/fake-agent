package com.fakeagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 大模型调用配置。
 *
 * <p>每个场景一组配置（url / apiKey / modelName），通过
 * {@code llm.profiles.<场景名>} 配置；{@code llm.default-profile} 指定默认场景。
 */
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    /** 默认场景名，对应 profiles 中的 key */
    private String defaultProfile = "default";

    /** 场景名 -> 该场景的连接参数 */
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

    public String getDefaultProfile() {
        return defaultProfile;
    }

    public void setDefaultProfile(String defaultProfile) {
        this.defaultProfile = defaultProfile;
    }

    public Map<String, Profile> getProfiles() {
        return profiles;
    }

    public static class Profile {

        /** OpenAI 兼容服务的根地址，例如 http://127.0.0.1:53803/v1 */
        private String baseUrl;

        /** API Key，本地模型可填任意占位值 */
        private String apiKey;

        /** 请求体中 model 字段的值 */
        private String modelName;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModelName() {
            return modelName;
        }

        public void setModelName(String modelName) {
            this.modelName = modelName;
        }
    }
}
