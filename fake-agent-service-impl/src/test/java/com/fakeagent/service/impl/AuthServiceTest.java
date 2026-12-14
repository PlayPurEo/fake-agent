package com.fakeagent.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fakeagent.config.AuthContext;
import com.fakeagent.dao.FileAccountRepository;
import com.fakeagent.model.dto.Account;
import com.fakeagent.model.dto.PasswordChangeRequest;
import com.fakeagent.model.dto.RegisterRequest;
import com.fakeagent.model.dto.UserView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code AuthServiceImpl} 的业务语义测试：注册校验、哈希落盘、当前身份读取与改密。
 *
 * <p>用 {@code @TempDir} 隔离 {@code users.json}，通过 {@code ReflectionTestUtils}
 * 注入临时文件仓储与真实 BCrypt 编码器，不启动 Spring 容器；涉及身份的调用统一
 * 用 {@code AuthContext.withUser} 注入 Reactor Context。
 */
class AuthServiceTest {

    private static final String USER_ID = "u1";

    private static final String USERNAME = "alice";

    private static final String PASSWORD = "secret";

    @TempDir
    Path root;

    private AuthServiceImpl service;

    private FileAccountRepository store;

    private PasswordEncoder encoder;

    /** 每个用例使用独立的临时目录、仓储与实现类实例，避免互相污染。 */
    @BeforeEach
    void setUp() throws IOException {
        store = new FileAccountRepository(root, new ObjectMapper());
        encoder = new BCryptPasswordEncoder();
        service = new AuthServiceImpl();
        ReflectionTestUtils.setField(service, "store", store);
        ReflectionTestUtils.setField(service, "encoder", encoder);
    }

    /** register 生成 UUID 形式的 userId、默认 USER 角色，并把 BCrypt 哈希写进 users.json。 */
    @Test
    void registerCreatesUuidUserRoleAndBcryptHash() {
        UserView view = service.register(request("alice", "secret")).block();

        assertNotNull(view);
        assertEquals(UUID.fromString(view.getUserId()).toString(), view.getUserId());
        assertEquals("alice", view.getUsername());
        assertEquals(Collections.singletonList("USER"), view.getRoles());
        Account account = store.findByUsername("alice");
        assertNotNull(account);
        assertEquals(view.getUserId(), account.getUserId());
        assertNotEquals("secret", account.getPasswordHash());
        assertTrue(account.getPasswordHash().startsWith("$2a$"), "密码须为 BCrypt 哈希");
        assertTrue(encoder.matches("secret", account.getPasswordHash()));
        assertFalse(viewHasPasswordHashField(), "对外视图不得含密码哈希字段");
    }

    /** 用户名重复时不覆盖已有账号，返回 409 CONFLICT。 */
    @Test
    void registerRejectsDuplicateUsernameWithConflict() {
        service.register(request("alice", "secret")).block();
        String hashBefore = store.findByUsername("alice").getPasswordHash();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.register(request("alice", "another")).block());

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(hashBefore, store.findByUsername("alice").getPasswordHash());
    }

    /** 空用户名与空密码都在进入仓储前被拒绝，返回 400 BAD_REQUEST。 */
    @Test
    void registerRejectsBlankUsernameAndPassword() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.register(request("", "secret")).block()).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.register(request("alice", "")).block()).getStatus());
        assertFalse(Files.exists(root.resolve("users.json")), "非法请求不得落盘");
    }

    /** me() 从当前身份还原账号，返回的视图不含哈希字段。 */
    @Test
    void meReturnsCurrentUserWithoutHash() throws IOException {
        createUser();

        UserView view = asUser(service.me()).block();

        assertNotNull(view);
        assertEquals(USER_ID, view.getUserId());
        assertEquals(USERNAME, view.getUsername());
        assertEquals(Collections.singletonList("USER"), view.getRoles());
        assertFalse(viewHasPasswordHashField(), "对外视图不得含密码哈希字段");
    }

    /** 旧密码错误时改密失败且不改变哈希；成功后哈希改变并可用新密码校验通过。 */
    @Test
    void changePasswordChecksOldPasswordAndPersistsNewHash() throws IOException {
        createUser();
        String hashBefore = store.findByUsername(USERNAME).getPasswordHash();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> asUser(service.changePassword(change("wrong", "newSecret"))).block());
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertEquals(hashBefore, store.findByUsername(USERNAME).getPasswordHash());

        asUser(service.changePassword(change(PASSWORD, "newSecret"))).block();

        String hashAfter = store.findByUsername(USERNAME).getPasswordHash();
        assertNotEquals(hashBefore, hashAfter);
        assertTrue(encoder.matches("newSecret", hashAfter));
        assertFalse(encoder.matches(PASSWORD, hashAfter));
        String content = new String(Files.readAllBytes(root.resolve("users.json")));
        assertFalse(content.contains("newSecret"), "users.json 只写 BCrypt 哈希");
    }

    /** 构造注册入参。 */
    private static RegisterRequest request(String username, String password) {
        return RegisterRequest.builder().username(username).password(password).build();
    }

    /** 构造改密入参。 */
    private static PasswordChangeRequest change(String oldPassword, String newPassword) {
        return PasswordChangeRequest.builder().oldPassword(oldPassword).newPassword(newPassword).build();
    }

    /** 给需要身份的调用注入与 createUser 一致的登录主体。 */
    private static <T> Mono<T> asUser(Mono<T> mono) {
        return mono.contextWrite(AuthContext.withUser(USER_ID, USERNAME, List.of("USER")));
    }

    /** 直接经仓储准备一个已存在的普通用户，用于 me 与 changePassword 用例。 */
    private void createUser() throws IOException {
        store.create(Account.builder()
                .userId(USER_ID)
                .username(USERNAME)
                .passwordHash(encoder.encode(PASSWORD))
                .roles(Arrays.asList("USER"))
                .createdAt(1734163200000L)
                .build());
    }

    /** 检查对外视图类型本身没有 passwordHash 字段。 */
    private static boolean viewHasPasswordHashField() {
        return Arrays.stream(UserView.class.getDeclaredFields())
                .anyMatch(field -> "passwordHash".equals(field.getName()));
    }
}
