package com.fakeagent.config;

import com.fakeagent.model.dto.Account;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 供 Spring Security 使用的登录主体，在标准 {@code UserDetails} 上携带稳定的
 * {@code userId}，使 Service 层能从安全上下文取得会话隔离所需的归属标识。
 *
 * <p>与 {@code Account} 的区别：本类只在认证链路与 Reactor Context 中存在，
 * 不含 {@code createdAt} 等持久化字段；{@code Account} 是文件仓储的持久化对象，
 * 不应直接作为 principal 暴露给上层。
 */
public class LoginUser extends User {

    private static final long serialVersionUID = 1L;

    /** 稳定账号 ID，创建后不变 */
    private final String userId;

    /**
     * 由持久化账号构造登录主体。
     *
     * <p>密码字段使用账号中已存的 BCrypt 哈希，供 {@code PasswordEncoder} 校验；
     * {@code roles} 为空时视作无角色，第一版不做接口级角色区分。
     *
     * @param a 已持久化的账号，须含 {@code username}、{@code passwordHash} 与 {@code userId}
     */
    public LoginUser(Account a) {
        super(a.getUsername(), a.getPasswordHash(), authoritiesFrom(a.getRoles()));
        this.userId = a.getUserId();
    }

    /**
     * 返回用于数据隔离的稳定账号 ID。
     *
     * @return 账号 ID，不随用户名变化
     */
    public String getUserId() {
        return userId;
    }

    /** 角色名直接映射为 authority；第一版没有 hasRole 判断，不加 ROLE_ 前缀。 */
    private static Collection<? extends GrantedAuthority> authoritiesFrom(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            return Collections.emptyList();
        }
        return roles.stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList());
    }
}
