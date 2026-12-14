package com.fakeagent.service;

import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.SessionSummary;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * 聊天会话的查询与删除入口，负责已保存会话文件的读取与维护。
 *
 * <p>本接口只处理“已经落盘的会话”：会话的创建、历史上下文拼接与追加轮次由
 * {@code LlmService.streamChat} 与 {@code ChatSessionServiceImpl.streamTurn} 在生成过程中完成。
 * Controller 只依赖本接口，不关心会话是存在文件还是其它介质中。
 *
 * <p>所有方法均按当前登录用户隔离：{@code userId} 由实现从 Reactor Context 的
 * Spring Security 上下文读取，绝不来自请求体；归属不匹配的会话视为不存在，
 * 返回空列表或以 {@code 404 NOT_FOUND} 终止，不返回 {@code 403} 以免暴露 ID 是否存在；
 * 未登录时以 {@code 401 UNAUTHORIZED} 终止。
 */
public interface ChatSessionService {

    /**
     * 列出当前用户已保存会话的摘要（会话 ID、标题、更新时间），按更新时间倒序，最近更新的排在最前。
     *
     * <p>摘要来自启动时按用户目录扫描会话目录建立的内存索引，不逐条读取会话正文；
     * 只返回归属当前用户的摘要，没有会话时返回空列表。未登录以 {@code 401 UNAUTHORIZED} 终止。
     *
     * @return 按更新时间倒序排列的当前用户会话摘要列表
     */
    Mono<List<SessionSummary>> list();

    /**
     * 按 ID 读取一个完整会话，包含摘要与全部已提交的问答轮次（每轮含当时的图片数据）。
     *
     * <p>只在当前用户的目录中查找，归属不匹配视为不存在，以 {@code 404 NOT_FOUND} 错误终止；
     * 未登录以 {@code 401 UNAUTHORIZED} 终止。文件读取是阻塞 IO，实现中会切换到
     * boundedElastic 调度器执行，不占用事件循环线程。
     *
     * @param id 会话 ID，须为当前用户已保存的会话
     * @return 会话内容；不存在时以 {@code 404 NOT_FOUND} 错误终止
     */
    Mono<ChatSession> find(UUID id);

    /**
     * 删除当前用户的一个会话：移除其持久化文件及内存中的摘要索引，操作不可恢复。
     *
     * <p>只在当前用户的目录中删除，归属不匹配视为不存在且保持幂等，不报错，也不返回
     * {@code 403}；未登录以 {@code 401 UNAUTHORIZED} 终止。若该会话正在生成回答，则拒绝删除
     * 并返回 {@code 409 CONFLICT}，避免生成完成后又把内容写回；生成中的判定按
     * {@code userId + ":" + id} 复合锁 key 计算，不影响其它用户的同 ID 会话。
     *
     * @param id 要删除的会话 ID
     * @return 删除完成时结束的空 {@code Mono}
     */
    Mono<Void> delete(UUID id);
}
