package com.fakeagent.model.enums;

/**
 * 大模型调用场景枚举。
 *
 * <p>每个枚举值对应 application.yml 中 llm.profiles 下的一个配置名。
 * 业务代码通过枚举值显式指定 profile，不依赖 llm.default-profile。
 */
public enum LlmScenario {

    /** 用例评审场景（补充用例也复用该模型的配置） */
    CASE_REVIEW("case-review");

    private final String profileName;

    LlmScenario(String profileName) {
        this.profileName = profileName;
    }

    public String getProfileName() {
        return profileName;
    }
}
