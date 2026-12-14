package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 对外返回的账号视图，供 {@code /api/auth/register} 与 {@code /api/auth/me} 使用。
 *
 * <p>刻意只包含 {@code userId}、{@code username}、{@code roles}，不含
 * {@code passwordHash} 或任何密码字段，避免哈希经 HTTP 响应泄露。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserView implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 稳定账号 ID */
    private String userId;

    /** 登录用户名 */
    private String username;

    /** 角色列表，第一版不用于接口级鉴权 */
    private List<String> roles;
}
