package com.fakeagent.dao;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fakeagent.model.dto.Account;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账号文件仓储的落盘行为测试：管理员种子化、唯一性约束、重启后哈希保持与无明文。
 */
class FileAccountRepositoryTest {

    private static final String HASH_ADMIN = hash('A');

    private static final String HASH_ADMIN_CHANGED = hash('B');

    private static final String HASH_OTHER = hash('C');

    private static final String HASH_ALICE = hash('D');

    private static final String HASH_ALICE_CHANGED = hash('E');

    /** 生成形如 BCrypt 哈希的测试串，仓储只把它当作不透明字符串保存。 */
    private static String hash(char filler) {
        return "$2a$10$" + String.valueOf(filler).repeat(53);
    }

    @TempDir
    Path root;

    /** 空文件时 ensureAdmin 写入 u_admin/admin，且只落 BCrypt 哈希不落明文。 */
    @Test
    void ensureAdminWritesAdminWithHashOnly() throws IOException {
        FileAccountRepository repository = open();

        repository.ensureAdmin(HASH_ADMIN);

        Account admin = repository.findByUsername("admin");
        assertNotNull(admin);
        assertEquals("u_admin", admin.getUserId());
        assertEquals("admin", admin.getUsername());
        assertEquals(HASH_ADMIN, admin.getPasswordHash());
        assertEquals(Collections.singletonList("ADMIN"), admin.getRoles());
        assertEquals("u_admin", repository.findByUserId("u_admin").orElseThrow(AssertionError::new).getUserId());
        assertFalse("admin".equals(admin.getPasswordHash()), "哈希不能等于明文密码");
        String content = usersFileContent();
        assertTrue(content.contains(HASH_ADMIN));
        assertFalse(content.contains("\"password\""), "文件不得出现明文字段");
    }

    /** 账号表非空时二次 ensureAdmin 是空操作，不覆盖改密后的哈希。 */
    @Test
    void ensureAdminDoesNotOverwriteChangedHash() throws IOException {
        FileAccountRepository repository = open();
        repository.ensureAdmin(HASH_ADMIN);
        Account admin = repository.findByUsername("admin");
        admin.setPasswordHash(HASH_ADMIN_CHANGED);
        repository.update(admin);

        repository.ensureAdmin(HASH_OTHER);
        FileAccountRepository restarted = open();
        restarted.ensureAdmin(HASH_OTHER);

        assertEquals(HASH_ADMIN_CHANGED, restarted.findByUsername("admin").getPasswordHash());
        assertFalse(usersFileContent().contains(HASH_OTHER));
    }

    /** create 后可按 username 与 userId 读回完整账号。 */
    @Test
    void createThenReadBackByUsername() throws IOException {
        FileAccountRepository repository = open();

        repository.create(account("u1", "alice", HASH_ALICE));

        Account alice = repository.findByUsername("alice");
        assertNotNull(alice);
        assertEquals("u1", alice.getUserId());
        assertEquals(HASH_ALICE, alice.getPasswordHash());
        assertEquals(Collections.singletonList("USER"), alice.getRoles());
        Optional<Account> byId = repository.findByUserId("u1");
        assertTrue(byId.isPresent());
        assertEquals("alice", byId.get().getUsername());
    }

    /** 重复 username 的 create 抛 IllegalArgumentException，且不改动已有账号。 */
    @Test
    void createRejectsDuplicateUsername() throws IOException {
        FileAccountRepository repository = open();
        repository.create(account("u1", "alice", HASH_ALICE));

        assertThrows(IllegalArgumentException.class,
                () -> repository.create(account("u2", "alice", HASH_ALICE_CHANGED)));

        assertEquals(HASH_ALICE, repository.findByUsername("alice").getPasswordHash());
        assertFalse(repository.findByUserId("u2").isPresent());
        assertFalse(usersFileContent().contains(HASH_ALICE_CHANGED));
    }

    /** update 后重启实例哈希仍是新值，文件内容不含旧哈希也不含明文。 */
    @Test
    void updatePersistsNewHashAcrossRestart() throws IOException {
        FileAccountRepository repository = open();
        repository.create(account("u1", "alice", HASH_ALICE));
        Account alice = repository.findByUsername("alice");
        alice.setPasswordHash(HASH_ALICE_CHANGED);
        repository.update(alice);

        FileAccountRepository restarted = open();

        assertEquals(HASH_ALICE_CHANGED, restarted.findByUsername("alice").getPasswordHash());
        assertEquals(HASH_ALICE_CHANGED, restarted.findByUserId("u1")
                .orElseThrow(AssertionError::new).getPasswordHash());
        String content = usersFileContent();
        assertTrue(content.contains(HASH_ALICE_CHANGED));
        assertFalse(content.contains(HASH_ALICE), "旧哈希不应残留");
        assertFalse(content.contains("\"password\""), "文件不得出现明文字段");
    }

    /** 构造一个使用独立根目录的仓储实例，模拟进程重启。 */
    private FileAccountRepository open() throws IOException {
        return new FileAccountRepository(root, new ObjectMapper());
    }

    /** 读取 users.json 原始文本，用于断言哈希与明文约束。 */
    private String usersFileContent() throws IOException {
        return new String(Files.readAllBytes(root.resolve("users.json")));
    }

    /** 构造测试账号，roles 固定为 USER。 */
    private Account account(String userId, String username, String hash) {
        return Account.builder()
                .userId(userId)
                .username(username)
                .passwordHash(hash)
                .roles(Arrays.asList("USER"))
                .createdAt(1734163200000L)
                .build();
    }
}
