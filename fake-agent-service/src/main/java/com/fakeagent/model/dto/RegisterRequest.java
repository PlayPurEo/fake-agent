package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 注册接口的入参，对所有人开放。
 *
 * <p>{@code username} 长度 1–32 且全局唯一，{@code password} 只要求非空；
 * 密码在进入存储前由实现编码为 BCrypt 哈希，本对象只在请求链路内存活。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RegisterRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 期望使用的登录用户名 */
    private String username;

    /** 明文密码，仅用于本次注册校验与编码 */
    private String password;
}
