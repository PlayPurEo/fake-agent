package com.fakeagent.controller;

import com.fakeagent.model.dto.UserView;
import com.fakeagent.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.DelegatingWebFluxConfiguration;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@code AuthController} 的端点契约测试：状态码与响应体是否泄露密码哈希。
 *
 * <p>用 {@code ReflectionTestUtils} 注入 mock {@code AuthService}，通过
 * {@code WebTestClient.bindToController} 单独挂载控制器，验证真实 HTTP 状态码；
 * Controller 不读 {@code AuthContext}，因此不需要注入 Reactor Context。
 */
class AuthControllerTest {

    private static final String REGISTER_BODY = "{\"username\":\"alice\",\"password\":\"secret\"}";

    private static final String PASSWORD_BODY =
            "{\"oldPassword\":\"secret\",\"newPassword\":\"newSecret\"}";

    private AuthService authService;

    private WebTestClient client;

    /**
     * 每个用例重新构造控制器与 mock，避免桩相互干扰。
     *
     * <p>控制器实例以已注入的单例注册到测试上下文，避免容器的
     * {@code AutowiredAnnotationBeanPostProcessor} 再用不存在的 bean 覆盖该字段。
     */
    @BeforeEach
    void setUp() {
        AuthController controller = new AuthController();
        authService = mock(AuthService.class);
        ReflectionTestUtils.setField(controller, "authService", authService);
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.register(DelegatingWebFluxConfiguration.class);
        context.getBeanFactory().registerSingleton("authController", controller);
        context.refresh();
        client = WebTestClient.bindToApplicationContext(context).build();
    }

    /** 注册成功返回 201，响应体只有视图字段，不含密码哈希。 */
    @Test
    void registerReturnsCreatedWithoutHash() {
        when(authService.register(any())).thenReturn(Mono.just(view("u1", "alice")));

        client.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REGISTER_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.userId").isEqualTo("u1")
                .jsonPath("$.username").isEqualTo("alice")
                .jsonPath("$.roles[0]").isEqualTo("USER")
                .jsonPath("$.passwordHash").doesNotExist()
                .jsonPath("$.password").doesNotExist();
    }

    /** 用户名重复时服务层报 409，控制器原样传递该状态码。 */
    @Test
    void registerReturnsConflictOnDuplicateUsername() {
        when(authService.register(any())).thenReturn(
                Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, "username already exists")));

        client.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REGISTER_BODY)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.CONFLICT);
    }

    /** 已登录时 /me 返回当前用户名。 */
    @Test
    void meReturnsUsernameWhenAuthenticated() {
        when(authService.me()).thenReturn(Mono.just(view("u1", "alice")));

        client.get().uri("/api/auth/me")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.username").isEqualTo("alice")
                .jsonPath("$.passwordHash").doesNotExist();
    }

    /** 无身份时 /me 返回 401 JSON，而不是空响应或重定向。 */
    @Test
    void meReturnsUnauthorizedWhenNoUser() {
        when(authService.me()).thenReturn(Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED)));

        client.get().uri("/api/auth/me")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    /** 旧密码错误时改密返回 400。 */
    @Test
    void changePasswordReturnsBadRequestForWrongOldPassword() {
        when(authService.changePassword(any())).thenReturn(
                Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "old password does not match")));

        client.put().uri("/api/auth/password")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange()
                .expectStatus().isBadRequest();
    }

    /** 改密成功返回 200。 */
    @Test
    void changePasswordReturnsOkOnSuccess() {
        when(authService.changePassword(any())).thenReturn(Mono.empty());

        client.put().uri("/api/auth/password")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange()
                .expectStatus().isOk();
    }

    /** 构造不含密码字段的对外视图。 */
    private static UserView view(String userId, String username) {
        return UserView.builder()
                .userId(userId)
                .username(username)
                .roles(Collections.singletonList("USER"))
                .build();
    }
}
