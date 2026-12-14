package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 账号的持久化对象，对应 {@code users.json} 中的一个用户条目。
 *
 * <p>{@code userId} 是创建时一次生成的稳定标识，用于会话目录隔离；{@code username}
 * 只用于登录查找，第一版不提供改名。{@code passwordHash} 只存放 BCrypt 哈希，
 * 永不存放明文；{@code roles} 现在就写入（admin 为 {@code ADMIN}，注册用户为
 * {@code USER}），第一版仅预留，不做接口级角色区分。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class Account implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 稳定账号 ID，创建后不变 */
    private String userId;

    /** 登录用户名，全局唯一，长度 1–32 */
    private String username;

    /** BCrypt 密码哈希，绝不存明文 */
    private String passwordHash;

    /** 角色列表，第一版仅 ADMIN / USER */
    private List<String> roles;

    /** 创建时间，epoch 毫秒 */
    private long createdAt;
}
