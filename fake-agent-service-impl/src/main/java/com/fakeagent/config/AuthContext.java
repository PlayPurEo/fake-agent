package com.fakeagent.config;

import com.fakeagent.model.dto.Account;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

import java.util.List;

/**
 * 从 Reactor Context 中的 Spring Security 上下文读取当前登录用户 ID 的工具类。
 *
 * <p>Service 层只依赖本类取身份，{@code userId} 绝不来自请求体；Controller 不读
 * 安全上下文，因此可独立单测。本类不持有状态，也不负责登录认证，认证由
 * {@code SecurityWebFilterChain} 完成。
 */
public final class AuthContext {

    private AuthContext() {
    }

    /**
     * 读取当前登录用户的稳定账号 ID。
     *
     * <p>从 {@code ReactiveSecurityContextHolder} 取 {@code SecurityContext}，
     * 并要求 principal 为 {@code LoginUser}；无上下文、无认证或 principal 类型不符时
     * 以 {@code 401 UNAUTHORIZED} 的 {@code ResponseStatusException} 错误终止，
     * 不返回空值，避免调用方把「未登录」误当作正常空结果。
     *
     * @return 当前账号 ID；未登录时以 {@code 401 UNAUTHORIZED} 错误终止
     */
    public static Mono<String> currentUserId() {
        return ReactiveSecurityContextHolder.getContext()
                .flatMap(ctx -> {
                    Authentication authentication = ctx.getAuthentication();
                    if (authentication != null && authentication.getPrincipal() instanceof LoginUser) {
                        return Mono.just(((LoginUser) authentication.getPrincipal()).getUserId());
                    }
                    return unauthorized();
                })
                .switchIfEmpty(unauthorized());
    }

    /**
     * 构造一个带指定登录身份的 Reactor {@code Context}，供纯单元测试通过
     * {@code .contextWrite(AuthContext.withUser(...))} 注入身份。
     *
     * <p>只在内存中构造 principal 与已认证 token，不读写 {@code users.json}，
     * 也不产生 WebSession；传入的 {@code passwordHash} 为空串，因为单测不校验密码。
     *
     * @param userId   稳定账号 ID
     * @param username 登录用户名
     * @param roles    角色列表，可为 {@code null}
     * @return 可被 {@code contextWrite} 使用的 Reactor Context
     */
    public static Context withUser(String userId, String username, List<String> roles) {
        Account account = Account.builder()
                .userId(userId)
                .username(username)
                .passwordHash("")
                .roles(roles)
                .build();
        LoginUser principal = new LoginUser(account);
        Authentication authentication = new UsernamePasswordAuthenticationToken(
                principal, null, principal.getAuthorities());
        return ReactiveSecurityContextHolder.withAuthentication(authentication);
    }

    /** 统一的 401 错误，避免在无身份与 principal 非法两处重复构造。 */
    private static <T> Mono<T> unauthorized() {
        return Mono.error(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
}
