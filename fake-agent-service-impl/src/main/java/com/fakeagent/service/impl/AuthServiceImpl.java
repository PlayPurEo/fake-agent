package com.fakeagent.service.impl;

import com.fakeagent.config.AuthContext;
import com.fakeagent.model.dto.Account;
import com.fakeagent.model.dto.PasswordChangeRequest;
import com.fakeagent.model.dto.RegisterRequest;
import com.fakeagent.model.dto.UserView;
import com.fakeagent.service.AuthService;
import com.fakeagent.service.UserStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Collections;
import java.util.UUID;

/**
 * {@link AuthService} 的默认实现：负责参数校验、密码编码与校验、错误状态码语义，
 * 以及从 Reactor Context 读取当前身份。
 *
 * <p>与 {@code UserStore} 的边界是账号存取，与 Spring Security 的边界是登录认证；
 * 本类不实现登录，也不直接读 HTTP 请求。密码编码、比对与文件 IO 都是阻塞操作，
 * 统一切到 {@code Schedulers.boundedElastic()}；对外只返回不含哈希的
 * {@code UserView}。
 */
@Service
public class AuthServiceImpl implements AuthService {

    /** 用户名的最大长度，与设计文档第 4 节一致。 */
    private static final int MAX_USERNAME_LENGTH = 32;

    /** 注册用户默认角色，第一版不做接口级角色区分。 */
    private static final String ROLE_USER = "USER";

    @Autowired
    private UserStore store;

    @Autowired
    private PasswordEncoder encoder;

    /**
     * 注册新账号：校验入参后生成 UUID 形式的 {@code userId}，编码 BCrypt 哈希并落盘。
     *
     * <p>用户名长度 1–32 且唯一，密码只要求非空；空值或超长用户名以
     * {@code 400 BAD_REQUEST} 终止，用户名重复以 {@code 409 CONFLICT} 终止。
     * 编码与文件写入在 {@code Schedulers.boundedElastic()} 上执行，本方法不幂等。
     *
     * @param request 注册入参，含 {@code username} 与明文 {@code password}
     * @return 新建账号的对外视图，不含 {@code passwordHash}
     */
    @Override
    public Mono<UserView> register(RegisterRequest request) {
        if (request == null || isBlank(request.getUsername()) || isBlank(request.getPassword())
                || request.getUsername().length() > MAX_USERNAME_LENGTH) {
            return Mono.error(badRequest("username must be 1-32 chars and password must not be blank"));
        }
        return Mono.fromCallable(() -> {
            Account account = Account.builder()
                    .userId(UUID.randomUUID().toString())
                    .username(request.getUsername())
                    .passwordHash(encoder.encode(request.getPassword()))
                    .roles(Collections.singletonList(ROLE_USER))
                    .createdAt(System.currentTimeMillis())
                    .build();
            store.create(account);
            return toView(account);
        })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorMap(IllegalArgumentException.class,
                        e -> new ResponseStatusException(HttpStatus.CONFLICT, "username already exists", e));
    }

    /**
     * 读取当前登录账号的对外视图。
     *
     * <p>身份由 {@code AuthContext.currentUserId()} 提供，无身份或账号已不存在时
     * 以 {@code 401 UNAUTHORIZED} 终止；仓储查内存索引不阻塞，返回视图不含哈希。
     * 本方法是幂等的只读查询。
     *
     * @return 当前账号视图；未登录或账号失效时以 {@code 401 UNAUTHORIZED} 错误终止
     */
    @Override
    public Mono<UserView> me() {
        return AuthContext.currentUserId()
                .flatMap(userId -> Mono.justOrEmpty(store.findByUserId(userId)))
                .switchIfEmpty(Mono.error(unauthorized()))
                .map(AuthServiceImpl::toView);
    }

    /**
     * 修改当前登录账号的密码：先校验旧密码，再写入新密码的 BCrypt 哈希。
     *
     * <p>旧密码为空、新密码为空或旧密码不匹配时以 {@code 400 BAD_REQUEST} 终止，
     * 无身份或账号已不存在时以 {@code 401 UNAUTHORIZED} 终止；成功返回空的
     * {@code Mono<Void>}。密码比对、编码与文件写入都在
     * {@code Schedulers.boundedElastic()} 上执行，本方法不幂等且不强制退出登录。
     *
     * @param request 含 {@code oldPassword} 与 {@code newPassword} 的入参
     * @return 成功时为空的 {@code Mono<Void>}
     */
    @Override
    public Mono<Void> changePassword(PasswordChangeRequest request) {
        if (request == null || isBlank(request.getOldPassword()) || isBlank(request.getNewPassword())) {
            return Mono.error(badRequest("oldPassword and newPassword must not be blank"));
        }
        return AuthContext.currentUserId()
                .flatMap(userId -> Mono.fromCallable(() -> {
                    Account account = store.findByUserId(userId)
                            .orElseThrow(() -> unauthorized());
                    if (!encoder.matches(request.getOldPassword(), account.getPasswordHash())) {
                        throw badRequest("old password does not match");
                    }
                    account.setPasswordHash(encoder.encode(request.getNewPassword()));
                    store.update(account);
                    return account;
                }).subscribeOn(Schedulers.boundedElastic()))
                .then();
    }

    /** 把持久化账号裁剪为对外视图，避免哈希经 HTTP 响应泄露。 */
    private static UserView toView(Account account) {
        return UserView.builder()
                .userId(account.getUserId())
                .username(account.getUsername())
                .roles(account.getRoles())
                .build();
    }

    /** 统一的 400 错误构造，避免多处重复硬编码状态码与消息。 */
    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    /** 统一的 401 错误构造，用于身份无效或账号已不存在的场景。 */
    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    /** null 与纯空白都视作未填写，JDK 11 可用 {@code String.isBlank()}。 */
    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
