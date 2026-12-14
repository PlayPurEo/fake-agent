package com.fakeagent.service;

import com.fakeagent.model.dto.Account;

import java.io.IOException;
import java.util.Optional;

/**
 * 账号持久化入口，负责 {@code users.json} 中账号数据的读取与写入。
 *
 * <p>本接口只负责数据存储：密码的编码与校验由 {@code AuthService} 配合
 * {@code PasswordEncoder} 完成，登录时的用户查找与 {@code UserDetails} 转换由
 * {@code ReactiveUserDetailsService} 完成，调用方不应在本接口上做权限判断。
 * 实现为启动时全量加载的本地文件仓储，读方法访问内存，写方法是阻塞文件 IO，
 * 调用方需自行切换到 {@code Schedulers.boundedElastic()}。
 */
public interface UserStore {

    /**
     * 按用户名查找账号，供登录时构造 {@code UserDetails} 使用。
     *
     * <p>命中时返回完整账号（含 {@code passwordHash}），未命中返回 {@code null}；
     * 不抛异常，便于上层以 {@code Mono.empty()} 表达「用户不存在」，避免泄露查找细节。
     * 本方法只读内存索引，不阻塞。
     *
     * @param username 登录用户名
     * @return 对应账号；不存在时返回 {@code null}
     */
    Account findByUsername(String username);

    /**
     * 按稳定账号 ID 查找账号，用于从当前登录身份还原账号信息。
     *
     * <p>与 {@code findByUsername} 的区别是查询键为不可变的 {@code userId}，
     * 用户名未来若变化也不影响已落盘的会话归属。本方法只读内存索引，不阻塞。
     *
     * @param userId 稳定账号 ID
     * @return 对应账号；不存在时返回 {@code Optional.empty()}
     */
    Optional<Account> findByUserId(String userId);

    /**
     * 新建一个账号并持久化，用户名全局唯一。
     *
     * <p>用户名已存在时抛 {@code IllegalArgumentException}（上层转为
     * {@code 409 CONFLICT}），不覆盖已有账号；本方法不幂等。
     * 写入为阻塞文件 IO，采用临时文件加 {@code ATOMIC_MOVE} 原子替换。
     *
     * @param account 待创建账号，{@code passwordHash} 须已是 BCrypt 哈希
     * @throws IOException 文件写入失败时抛出，内存索引保持不变
     * @throws IllegalArgumentException 用户名重复时抛出
     */
    void create(Account account) throws IOException;

    /**
     * 按 {@code userId} 替换已有账号内容并持久化，主要用于改密后写入新哈希。
     *
     * <p>账号不存在时不做任何写入；本方法要求 {@code username} 不与其它账号冲突。
     * 写入为阻塞文件 IO，采用临时文件加 {@code ATOMIC_MOVE} 原子替换。
     *
     * @param account 含新哈希等内容的账号对象
     * @throws IOException 文件写入失败时抛出
     */
    void update(Account account) throws IOException;

    /**
     * 幂等地保证存在内置管理员账号 {@code u_admin/admin}。
     *
     * <p>仅当账号表为空时写入一次，且使用调用方传入的已编码哈希；
     * 表非空（含改过密后重启）时直接返回，绝不覆盖已有内容。
     * 写入为阻塞文件 IO。
     *
     * @param passwordHash 默认管理员密码经 BCrypt 编码后的哈希
     * @throws IOException 文件写入失败时抛出
     */
    void ensureAdmin(String passwordHash) throws IOException;
}
