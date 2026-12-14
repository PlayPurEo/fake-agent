package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 修改密码接口的入参，必须先校验旧密码。
 *
 * <p>当前登录用户从 Reactor Context 读取，不在本对象中携带 {@code userId}；
 * 两个字段都是明文，只在请求链路内存活，不会写入 {@code users.json}。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class PasswordChangeRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 当前密码，用于与已存 BCrypt 哈希比对 */
    private String oldPassword;

    /** 新密码，只要求非空，校验通过后编码为新哈希 */
    private String newPassword;
}
