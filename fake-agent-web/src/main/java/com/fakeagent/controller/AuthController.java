package com.fakeagent.controller;

import com.fakeagent.model.dto.PasswordChangeRequest;
import com.fakeagent.model.dto.RegisterRequest;
import com.fakeagent.model.dto.UserView;
import com.fakeagent.service.AuthService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * 账号相关 HTTP 端点：注册、读取当前登录用户、修改密码。
 *
 * <p>本控制器只做请求与响应的搬运，参数校验、密码编码、错误语义与身份读取都由
 * {@code AuthService} 负责；登录与退出由 Spring Security 的过滤链处理，不在此暴露。
 * 返回的 {@code UserView} 不含密码哈希，未登录相关的 {@code 401} 由服务层或过滤链给出。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired
    private AuthService authService;

    /**
     * 注册新账号。
     *
     * <p>成功返回 {@code 201 CREATED} 与不含 {@code passwordHash} 的账号视图；
     * 用户名或密码非法时由服务层给出 {@code 400 BAD_REQUEST}，用户名重复时给出
     * {@code 409 CONFLICT}。本端点在安全白名单内，无需登录，注册后前端自动调用
     * {@code POST /login}。
     *
     * @param request 含 {@code username} 与明文 {@code password} 的注册入参
     * @return 带 {@code 201 CREATED} 的账号视图
     */
    @PostMapping("/register")
    public Mono<ResponseEntity<UserView>> register(@RequestBody RegisterRequest request) {
        return authService.register(request)
                .map(view -> ResponseEntity.status(HttpStatus.CREATED).body(view));
    }

    /**
     * 读取当前登录账号。
     *
     * <p>已登录返回 {@code 200 OK} 与 {@code UserView}（含 {@code userId}、
     * {@code username}、{@code roles}，不含哈希）；无身份或账号失效时由服务层
     * 返回 {@code 401 UNAUTHORIZED}，供前端判空后渲染登录页。本端点是幂等只读查询。
     *
     * @return 当前账号视图；未登录时以 {@code 401 UNAUTHORIZED} 错误终止
     */
    @GetMapping("/me")
    public Mono<UserView> me() {
        return authService.me();
    }

    /**
     * 修改当前登录账号的密码。
     *
     * <p>成功返回 {@code 200 OK} 且无响应体；旧密码为空、新密码为空或旧密码不匹配时
     * 由服务层给出 {@code 400 BAD_REQUEST}，无身份时给出 {@code 401 UNAUTHORIZED}。
     * 当前用户 ID 只从安全上下文取得，不从请求体读取；改密后不强制退出登录。
     *
     * @param request 含 {@code oldPassword} 与 {@code newPassword} 的入参
     * @return 成功时为空的 {@code Mono<Void>}，对应 {@code 200 OK}
     */
    @PutMapping("/password")
    public Mono<Void> changePassword(@RequestBody PasswordChangeRequest request) {
        return authService.changePassword(request);
    }
}
