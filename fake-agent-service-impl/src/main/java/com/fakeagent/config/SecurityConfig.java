package com.fakeagent.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fakeagent.dao.FileAccountRepository;
import com.fakeagent.service.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * WebFlux 安全配置与账号存储装配。
 *
 * <p>认证由 Spring Security 的 {@code SecurityWebFilterChain} 完成，本类只装配
 * {@code PasswordEncoder}、共享的 {@code UserStore}、{@code ReactiveUserDetailsService}
 * 与过滤链；业务身份的读取交给 {@code AuthContext}。
 *
 * <p>第一版按设计文档第 8 节关闭 CSRF，靠同源与 cookie {@code SameSite=Lax} 兜底，
 * 省掉前端 XSRF-TOKEN 往返；若对外开放公网应改用
 * {@code CookieServerCsrfTokenRepository} 重新开启。未登录统一由
 * {@code authenticationEntryPoint} 返回 {@code 401} + JSON，不做 302 重定向；
 * 已登录但拒绝访问仍由默认的 {@code accessDeniedHandler} 返回 {@code 403}，
 * 两者语义分开。
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityConfig.class);

    /** 内置管理员账号的用户名与初始密码，仅在账号表为空时种子化一次。 */
    private static final String ADMIN_USERNAME = "admin";

    /** 管理员的稳定账号 ID，用于判断是否已经完成种子化。 */
    private static final String ADMIN_USER_ID = "u_admin";

    /** 表单登录成功 / 失败与未登录的统一 JSON 响应体，不回显用户名等敏感信息。 */
    private static final String OK_BODY = "{\"authenticated\":true}";

    private static final String UNAUTHORIZED_BODY = "{\"error\":\"unauthorized\"}";

    /**
     * 提供全链路共用的 BCrypt 编码器。
     *
     * <p>注册与改密用它生成哈希，Spring Security 的
     * {@code ReactiveAuthenticationManager} 也用它校验登录密码，必须是同一实现。
     *
     * @return BCrypt 密码编码器
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 创建共享的账号文件仓储并在空表时种子化内置管理员。
     *
     * <p>{@code users.json} 位于 {@code fake-agent.auth.directory}，默认
     * {@code ~/.fake-agent}，可用启动参数覆盖。{@code ensureAdmin} 内部仅在账号表
     * 为空时写入一次，因此重启不会覆盖用户改过的 admin 密码；写入的永远是
     * BCrypt 哈希而非明文。构造与种子化是阻塞 IO，发生在容器启动阶段。
     *
     * @param mapper    JSON 序列化器
     * @param encoder   用于编码初始密码 {@code admin} 的 BCrypt 编码器
     * @param directory 账号目录，默认 {@code ${user.home}/.fake-agent}
     * @return 供 {@code AuthServiceImpl}、登录查询与种子化共用的同一实例
     * @throws IOException 创建目录、读取或写入账号文件失败时抛出，启动随即失败
     */
    @Bean
    public UserStore userStore(ObjectMapper mapper, PasswordEncoder encoder,
                               @Value("${fake-agent.auth.directory:${user.home}/.fake-agent}") String directory)
            throws IOException {
        FileAccountRepository repository = new FileAccountRepository(Path.of(directory), mapper);
        boolean before = repository.findByUserId(ADMIN_USER_ID).isPresent();
        repository.ensureAdmin(encoder.encode(ADMIN_USERNAME));
        if (!before && repository.findByUserId(ADMIN_USER_ID).isPresent()) {
            LOGGER.info("首次启动已创建默认管理员 {}，请尽快修改密码", ADMIN_USERNAME);
        }
        return repository;
    }

    /**
     * 按用户名向 Spring Security 提供 {@code UserDetails}。
     *
     * <p>读取内存索引的调用放在 {@code Schedulers.boundedElastic()}；查不到时仓储
     * 返回 {@code null}，{@code Mono.fromCallable} 自然成为 {@code Mono.empty()}，
     * 不抛异常，由认证管理器统一转成登录失败，避免泄露「用户不存在」的细节。
     * principal 为 {@code LoginUser}，携带会话隔离所需的 {@code userId}。
     *
     * @param store 共享的账号仓储
     * @return 按用户名查询的响应式用户详情服务
     */
    @Bean
    public ReactiveUserDetailsService reactiveUserDetailsService(UserStore store) {
        return username -> Mono.fromCallable(() -> store.findByUsername(username))
                .subscribeOn(Schedulers.boundedElastic())
                .map(LoginUser::new)
                .map(UserDetails.class::cast);
    }

    /**
     * 组装 WebFlux 安全过滤链。
     *
     * <p>白名单（注册、{@code /me}、表单登录、退出）放行，其余请求要求已认证；
     * 表单登录默认处理 {@code POST /login}，成功返回 {@code 200} JSON、失败返回
     * {@code 401} JSON；退出地址改为 {@code /api/auth/logout}，成功也返回
     * {@code 200} JSON 以避免默认的 302 重定向。未认证由
     * {@code authenticationEntryPoint} 返回 {@code 401} JSON，权限不足仍走默认的
     * {@code 403}，不混淆两者。CSRF 按第一版取舍关闭，理由见类级 Javadoc。
     *
     * @param http 由 {@code @EnableWebFluxSecurity} 提供的 {@code ServerHttpSecurity} 原型
     * @return 生效的安全过滤链
     */
    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(ex -> ex.pathMatchers(
                                "/api/auth/register", "/api/auth/me", "/login", "/api/auth/logout")
                        .permitAll()
                        .anyExchange().authenticated())
                .formLogin(form -> form
                        .authenticationSuccessHandler((exchange, authentication) ->
                                writeJson(exchange.getExchange().getResponse(), HttpStatus.OK, OK_BODY))
                        .authenticationFailureHandler((exchange, exception) ->
                                writeJson(exchange.getExchange().getResponse(), HttpStatus.UNAUTHORIZED,
                                        UNAUTHORIZED_BODY)))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler((exchange, authentication) ->
                                writeJson(exchange.getExchange().getResponse(), HttpStatus.OK, OK_BODY)))
                .exceptionHandling(e -> e.authenticationEntryPoint((exchange, exception) ->
                        writeJson(exchange.getResponse(), HttpStatus.UNAUTHORIZED, UNAUTHORIZED_BODY)))
                .build();
    }

    /**
     * 直接向响应写一段固定 JSON，用于认证链路上的成功与失败反馈。
     *
     * <p>设置状态码与 {@code application/json} 后只写一个 {@code DataBuffer}；
     * 不设置 {@code Location} 头，保证任何认证失败都不是 302 重定向。
     *
     * @param response 当前 HTTP 响应
     * @param status   要写入的 HTTP 状态码
     * @param body     已构造好的 JSON 文本
     * @return 响应写完后的空 {@code Mono<Void>}
     */
    private static Mono<Void> writeJson(ServerHttpResponse response, HttpStatus status, String body) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
