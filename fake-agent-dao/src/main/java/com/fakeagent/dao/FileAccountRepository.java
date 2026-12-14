package com.fakeagent.dao;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fakeagent.model.dto.Account;
import com.fakeagent.service.UserStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 账号的本地 JSON 文件仓储，把账号全量保存在 {@code <root>/users.json}。
 *
 * <p>启动时把文件全量读入内存索引，读方法只访问内存；写方法在进程内锁保护下先写
 * 同目录临时文件，再以 {@code ATOMIC_MOVE} + {@code REPLACE_EXISTING} 原子替换，
 * 与 {@code FileSessionRepository} 同构。只持久化 {@code passwordHash}，
 * 绝不写入明文密码；文件权限尽量限制为 {@code rw-------}。
 * 本类不负责密码编码与身份校验，也不负责阻塞 IO 的线程切换，由调用方处理。
 */
public class FileAccountRepository implements UserStore {

    private static final String ADMIN_USER_ID = "u_admin";

    private static final String ADMIN_USERNAME = "admin";

    private static final String FILE_NAME = "users.json";

    private static final String TEMP_FILE_NAME = "users.json.tmp";

    private final Path root;

    private final Path file;

    private final ObjectMapper mapper;

    private final Map<String, Account> byUsername = new ConcurrentHashMap<>();

    private final Object lock = new Object();

    /**
     * 创建仓储并全量加载已有账号。
     *
     * <p>{@code root} 为账号目录根路径（默认 {@code ~/.fake-agent}），不存在时自动创建；
     * {@code users.json} 不存在或为空时视作空账号表，等待 {@code ensureAdmin} 种子化。
     *
     * @param root   账号目录根路径
     * @param mapper JSON 序列化器
     * @throws IOException 创建目录或读取已有账号文件失败时抛出
     */
    public FileAccountRepository(Path root, ObjectMapper mapper) throws IOException {
        this.root = Files.createDirectories(root);
        this.file = this.root.resolve(FILE_NAME);
        this.mapper = mapper;
        if (Files.exists(file)) {
            loadAll();
        }
    }

    /**
     * 按用户名查找账号。
     *
     * <p>命中时返回完整账号（含 {@code passwordHash}），未命中返回 {@code null}；
     * 本方法只读内存索引，不阻塞，也不抛异常，便于登录链路把「用户不存在」
     * 表达为 {@code Mono.empty()}。
     *
     * @param username 登录用户名
     * @return 对应账号；不存在时返回 {@code null}
     */
    @Override
    public Account findByUsername(String username) {
        return byUsername.get(username);
    }

    /**
     * 按稳定账号 ID 查找账号。
     *
     * <p>账号规模小且全量在内存，直接扫描内存索引；本方法不阻塞。
     *
     * @param userId 稳定账号 ID
     * @return 对应账号；不存在时返回 {@code Optional.empty()}
     */
    @Override
    public Optional<Account> findByUserId(String userId) {
        return byUsername.values().stream()
                .filter(account -> Objects.equals(userId, account.getUserId()))
                .findFirst();
    }

    /**
     * 新建账号并落盘，用户名全局唯一。
     *
     * <p>用户名已存在时抛 {@code IllegalArgumentException}，不改动内存与文件；
     * 写入为阻塞文件 IO，在 {@code lock} 保护下原子替换 {@code users.json}。
     *
     * @param account 待创建账号，{@code passwordHash} 须已是 BCrypt 哈希
     * @throws IOException 文件写入失败时抛出，内存索引保持不变
     * @throws IllegalArgumentException 用户名重复时抛出
     */
    @Override
    public void create(Account account) throws IOException {
        synchronized (lock) {
            if (byUsername.containsKey(account.getUsername())) {
                throw new IllegalArgumentException("Username already exists: " + account.getUsername());
            }
            Map<String, Account> next = new LinkedHashMap<>(byUsername);
            next.put(account.getUsername(), account);
            persist(next);
        }
    }

    /**
     * 按 {@code userId} 替换已有账号并落盘，主要用于改密后写入新哈希。
     *
     * <p>找不到对应 {@code userId} 时不做任何写入；写入为阻塞文件 IO，
     * 在 {@code lock} 保护下原子替换 {@code users.json}。
     *
     * @param account 含新哈希等内容的账号对象
     * @throws IOException 文件写入失败时抛出，内存索引保持不变
     */
    @Override
    public void update(Account account) throws IOException {
        synchronized (lock) {
            Optional<String> key = byUsername.values().stream()
                    .filter(existing -> Objects.equals(account.getUserId(), existing.getUserId()))
                    .map(Account::getUsername)
                    .findFirst();
            if (!key.isPresent()) {
                return;
            }
            Map<String, Account> next = new LinkedHashMap<>(byUsername);
            next.remove(key.get());
            next.put(account.getUsername(), account);
            persist(next);
        }
    }

    /**
     * 幂等地保证存在内置管理员账号 {@code u_admin/admin}。
     *
     * <p>仅当账号表为空时写入一次，角色为 {@code ADMIN}，密码使用调用方传入的
     * 已编码哈希；表非空（含改密后重启）时直接返回，绝不覆盖已有内容。
     *
     * @param passwordHash 默认管理员密码经 BCrypt 编码后的哈希
     * @throws IOException 文件写入失败时抛出，内存索引保持不变
     */
    @Override
    public void ensureAdmin(String passwordHash) throws IOException {
        synchronized (lock) {
            if (!byUsername.isEmpty()) {
                return;
            }
            Account admin = Account.builder()
                    .userId(ADMIN_USER_ID)
                    .username(ADMIN_USERNAME)
                    .passwordHash(passwordHash)
                    .roles(Collections.singletonList("ADMIN"))
                    .createdAt(System.currentTimeMillis())
                    .build();
            Map<String, Account> next = new LinkedHashMap<>(byUsername);
            next.put(ADMIN_USERNAME, admin);
            persist(next);
        }
    }

    /** 启动时把文件全量读入内存索引；空文件或无 users 字段时视作空账号表。 */
    private void loadAll() throws IOException {
        if (Files.size(file) == 0L) {
            return;
        }
        AccountFile accountFile = mapper.readValue(file.toFile(), AccountFile.class);
        if (accountFile == null || accountFile.users == null) {
            return;
        }
        for (Account account : accountFile.users) {
            byUsername.put(account.getUsername(), account);
        }
    }

    /**
     * 把目标状态写盘后再同步内存索引，保证写失败时索引不变。
     *
     * <p>调用方必须持有 {@code lock}；{@code retainAll} 只移除本次确实被替换掉的键。
     */
    private void persist(Map<String, Account> next) throws IOException {
        writeFile(next);
        byUsername.keySet().retainAll(next.keySet());
        byUsername.putAll(next);
    }

    /**
     * 全量写 {@code users.json}：写临时文件、限制权限、原子替换、失败删临时文件。
     *
     * <p>临时文件写在目标同目录，保证 {@code ATOMIC_MOVE} 在同一文件系统内完成。
     */
    private void writeFile(Map<String, Account> next) throws IOException {
        Path temp = root.resolve(TEMP_FILE_NAME);
        try {
            AccountFile accountFile = new AccountFile();
            accountFile.users = new ArrayList<>(next.values());
            mapper.writeValue(temp.toFile(), accountFile);
            restrictToOwner(temp);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** 把账号文件限制为 rw-------；非 POSIX 文件系统不支持时跳过。 */
    private void restrictToOwner(Path path) throws IOException {
        try {
            Files.setPosixFilePermissions(path,
                    EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
            // 非 POSIX 文件系统无法设置 POSIX 权限，按默认权限继续
        }
    }

    /** {@code users.json} 的持久化信封，Jackson 直接读写其 users 字段。 */
    private static class AccountFile {

        /** 全量账号列表 */
        public List<Account> users;
    }
}
