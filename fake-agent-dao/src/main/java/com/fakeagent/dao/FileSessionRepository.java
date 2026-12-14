package com.fakeagent.dao;

import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.SessionSummary;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 本地聊天会话文件仓库，会话按 {@code userId} 分目录存放：
 * {@code <根目录>/<userId>/<sessionId>.json}。
 *
 * <p>一个应用实例独占根目录；内存只保留已提交会话的摘要索引及其 {@code userId} 归属，
 * 索引按 {@code (userId, sessionId)} 复合键隔离，与生成中会话的锁 key 一致：
 * 不同用户即便使用同一个 {@code sessionId} 也各有独立条目，写入不会互相覆盖。
 * 查询与删除都带归属校验，归属不匹配视为不存在，不返回 {@code 403} 以免暴露 ID 是否存在。
 */
public class FileSessionRepository {

    private final Path directory;
    private final ObjectMapper mapper;
    private final Map<String, Indexed> index = new ConcurrentHashMap<>();

    /** 内存索引条目：摘要与其所属的 {@code userId}，用于归属校验与列表过滤。 */
    private static class Indexed {
        private final String userId;
        private final SessionSummary summary;

        Indexed(String userId, SessionSummary summary) {
            this.userId = userId;
            this.summary = summary;
        }
    }

    /**
     * 打开根目录并扫描 {@code root/<userId>/*.json} 建立索引。
     *
     * <p>根目录不存在时创建；根目录的直接子目录名即 {@code userId}，非目录与
     * 非 {@code *.json} 文件一律跳过，因此旧布局下根目录里的会话文件不会被扫到。
     *
     * @param directory 会话根目录，不再是单个用户的会话目录
     * @param mapper    会话文件的 JSON 映射器
     * @throws IOException 创建根目录或扫描摘要失败
     */
    public FileSessionRepository(Path directory, ObjectMapper mapper) throws IOException {
        this.directory = Files.createDirectories(directory);
        this.mapper = mapper;
        scan();
    }

    /** 两层扫描：先遍历用户子目录，再扫各自的 {@code *.json} 只读 summary，按复合键建索引。 */
    private void scan() throws IOException {
        try (DirectoryStream<Path> userDirectories = Files.newDirectoryStream(directory)) {
            for (Path userDirectory : userDirectories) {
                if (!Files.isDirectory(userDirectory)) {
                    continue;
                }
                String userId = userDirectory.getFileName().toString();
                try (DirectoryStream<Path> files = Files.newDirectoryStream(userDirectory, "*.json")) {
                    for (Path file : files) {
                        if (!Files.isRegularFile(file)) {
                            continue;
                        }
                        SessionSummary summary = readSummary(file);
                        index.put(key(userId, summary.getSessionId()), new Indexed(userId, summary));
                    }
                }
            }
        }
    }

    /** 流式只读会话文件中的 {@code summary} 字段，跳过其余字段（尤其是体积较大的轮次）。 */
    private SessionSummary readSummary(Path file) throws IOException {
        try (JsonParser parser = mapper.getFactory().createParser(file.toFile())) {
            if (parser.nextToken() == JsonToken.START_OBJECT) {
                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                    String field = parser.currentName();
                    parser.nextToken();
                    if ("summary".equals(field)) {
                        return mapper.readValue(parser, SessionSummary.class);
                    }
                    parser.skipChildren();
                }
            }
        }
        throw new IOException("Missing chat session summary: " + file);
    }

    /**
     * 列出指定用户的会话摘要，按更新时间倒序、会话 ID 升序排列。
     *
     * <p>只返回索引中归属匹配 {@code userId} 的摘要，不逐条读取会话正文；
     * 索引按 {@code (userId, sessionId)} 复合键隔离，其它用户的同 ID 条目不会混入。
     * 该用户没有会话或归属不匹配时视为不存在，返回空列表。
     *
     * @param userId 账号 ID，即根目录下的子目录名
     * @return 按更新时间倒序排列的会话摘要列表
     */
    public List<SessionSummary> list(String userId) {
        return index.values().stream()
                .filter(indexed -> indexed.userId.equals(userId))
                .map(indexed -> indexed.summary)
                .sorted(Comparator.comparingLong(SessionSummary::getUpdatedAt).reversed()
                        .thenComparing(SessionSummary::getSessionId))
                .collect(Collectors.toList());
    }

    /**
     * 按 ID 读取指定用户的完整会话（摘要与全部轮次）。
     *
     * <p>按 {@code (userId, sessionId)} 复合键取索引，归属不匹配视为不存在，返回
     * {@code Optional.empty()}，绝不读其它用户目录的文件。
     *
     * @param userId 账号 ID
     * @param id     会话 ID
     * @return 会话内容；不存在或归属不匹配时为空
     * @throws IOException 读取会话文件失败
     */
    public Optional<ChatSession> find(String userId, UUID id) throws IOException {
        Indexed indexed = index.get(key(userId, id));
        if (indexed == null || !indexed.userId.equals(userId)) {
            return Optional.empty();
        }
        return Optional.of(mapper.readValue(path(userId, id).toFile(), ChatSession.class));
    }

    /**
     * 写入（或覆盖）指定用户的会话并更新内存索引。
     *
     * <p>先 {@code createDirectories} 用户目录，临时文件建在该目录内，再以
     * {@code ATOMIC_MOVE} 原子替换目标文件，保证处于同一文件系统；失败时清理临时文件。
     * 索引只更新 {@code (userId, sessionId)} 对应的条目，不覆盖其它用户的同 ID 会话。
     *
     * @param userId  账号 ID
     * @param session 待落盘的会话，其 {@code summary.sessionId} 决定文件名
     * @throws IOException 创建目录、写临时文件或原子移动失败
     */
    public void save(String userId, ChatSession session) throws IOException {
        SessionSummary summary = session.getSummary();
        Path userDirectory = Files.createDirectories(directory.resolve(userId));
        Path temp = Files.createTempFile(userDirectory, ".turn-", ".tmp");
        try {
            mapper.writeValue(temp.toFile(), session);
            Files.move(temp, path(userId, summary.getSessionId()), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            index.put(key(userId, summary.getSessionId()), new Indexed(userId, summary));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * 删除指定用户的会话文件与内存索引，操作幂等。
     *
     * <p>按 {@code (userId, sessionId)} 复合键定位索引，归属不匹配视为不存在，
     * 不删除任何文件、不移除索引，也不影响其它用户的同 ID 会话。
     *
     * @param userId 账号 ID
     * @param id     会话 ID
     * @throws IOException 删除文件失败
     */
    public void delete(String userId, UUID id) throws IOException {
        String indexKey = key(userId, id);
        Indexed indexed = index.get(indexKey);
        if (indexed == null || !indexed.userId.equals(userId)) {
            return;
        }
        Files.deleteIfExists(path(userId, id));
        index.remove(indexKey, indexed);
    }

    /** 复合索引键 {@code userId + ":" + id}，与生成中会话的锁 key 保持一致。 */
    private String key(String userId, UUID id) {
        return userId + ":" + id;
    }

    /** 拼接 {@code <根目录>/<userId>/<id>.json} 的落盘路径。 */
    private Path path(String userId, UUID id) {
        return directory.resolve(userId).resolve(id + ".json");
    }
}
