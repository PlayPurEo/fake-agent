package com.fakeagent.service;

import com.fakeagent.model.dto.PasswordChangeRequest;
import com.fakeagent.model.dto.RegisterRequest;
import com.fakeagent.model.dto.UserView;
import reactor.core.publisher.Mono;

/**
 * 账号相关业务入口：注册、读取当前登录用户、修改密码。
 *
 * <p>与 {@code UserStore} 的职责边界是：本接口负责参数校验、密码编码与校验、
 * 错误语义以及从 Reactor Context 读取当前身份；{@code UserStore} 只做账号存取。
 * 与 Spring Security 的边界是：登录本身由过滤链的 {@code /login} 处理，
 * 本接口不实现登录。所有返回的 {@code UserView} 都不含密码哈希，
 * 当前用户 ID 只从安全上下文取得，绝不取自请求体。
 */
public interface AuthService {

    /**
     * 注册新账号：校验用户名与密码、生成 {@code userId} 并持久化 BCrypt 哈希。
     *
     * <p>用户名长度 1–32 且唯一，密码只要求非空；新用户默认 {@code USER} 角色。
     * 参数为空或非法时以 {@code 400 BAD_REQUEST} 错误终止，用户名重复时以
     * {@code 409 CONFLICT} 错误终止。编码与文件写入是阻塞操作，实现中切到
     * {@code Schedulers.boundedElastic()} 执行。本方法不幂等。
     *
     * @param request 注册入参，含 {@code username} 与明文 {@code password}
     * @return 新建账号的对外视图，不含 {@code passwordHash}
     */
    Mono<UserView> register(RegisterRequest request);

    /**
     * 读取当前登录账号的对外视图，供 {@code /api/auth/me} 判空使用。
     *
     * <p>无身份或身份无效时以 {@code 401 UNAUTHORIZED} 错误终止；
     * 有身份但账号已不存在时也以 {@code 401 UNAUTHORIZED} 错误终止。
     * 本方法是幂等的只读查询。
     *
     * @return 当前账号视图，不含 {@code passwordHash}
     */
    Mono<UserView> me();

    /**
     * 修改当前登录账号的密码：先校验旧密码，再写入新密码的 BCrypt 哈希。
     *
     * <p>旧密码不匹配时以 {@code 400 BAD_REQUEST} 错误终止，无身份时以
     * {@code 401 UNAUTHORIZED} 错误终止；成功返回空的 {@code Mono}。
     * 密码校验、编码与文件写入是阻塞操作，实现中切到
     * {@code Schedulers.boundedElastic()} 执行。本方法不幂等，且不强制退出登录。
     *
     * @param request 含 {@code oldPassword} 与 {@code newPassword} 的入参
     * @return 成功时为空的 {@code Mono<Void>}
     */
    Mono<Void> changePassword(PasswordChangeRequest request);
}
