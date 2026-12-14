package com.fakeagent.dao;

import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.ChatTurn;
import com.fakeagent.model.dto.SessionSummary;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话文件仓储按 userId 分目录隔离的落盘与索引行为测试。
 */
class FileSessionRepositoryTest {

    @TempDir
    Path root;

    /** 构造一个使用同一根目录的仓储实例，模拟进程重启后的重新扫描。 */
    private FileSessionRepository open() throws IOException {
        return new FileSessionRepository(root, new ObjectMapper());
    }

    /** 构造仅含摘要与空轮次列表的会话，供写入与索引断言使用。 */
    private ChatSession session(UUID id, String title) {
        return session(id, title, null);
    }

    /** 构造会话；answer 非空时额外带一轮问答，供断言 find 读回的是本用户正文。 */
    private ChatSession session(UUID id, String title, String answer) {
        List<ChatTurn> turns = new ArrayList<>();
        if (answer != null) {
            turns.add(ChatTurn.builder().prompt(title).answer(answer).build());
        }
        return ChatSession.builder()
                .summary(SessionSummary.builder().sessionId(id).title(title).updatedAt(1734163200000L).build())
                .turns(turns)
                .build();
    }

    /** 提取摘要列表中的会话 ID，便于断言归属过滤结果。 */
    private List<UUID> ids(List<SessionSummary> summaries) {
        return summaries.stream().map(SessionSummary::getSessionId).collect(Collectors.toList());
    }

    /** 提取摘要列表中的标题，便于区分同一 UUID 下两个用户的会话。 */
    private List<String> titles(List<SessionSummary> summaries) {
        return summaries.stream().map(SessionSummary::getTitle).collect(Collectors.toList());
    }

    /** 两个用户各存一个会话后，list 只返回指定用户的摘要。 */
    @Test
    void listReturnsOnlyTheGivenUsersSessions() throws IOException {
        FileSessionRepository repository = open();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        repository.save("u1", session(s1, "alice 的会话"));
        repository.save("u2", session(s2, "bob 的会话"));

        assertEquals(List.of(s1), ids(repository.list("u1")));
        assertEquals(List.of(s2), ids(repository.list("u2")));
        assertTrue(repository.list("u3").isEmpty());
    }

    /** 归属不匹配的 ID 在 find 中视为不存在，不返回 403 也不泄漏其它用户数据。 */
    @Test
    void findRejectsForeignSessionId() throws IOException {
        FileSessionRepository repository = open();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        repository.save("u1", session(s1, "alice 的会话"));
        repository.save("u2", session(s2, "bob 的会话"));

        assertTrue(repository.find("u2", s1).isEmpty());
        assertTrue(repository.find("u1", s1).isPresent());
        assertEquals("bob 的会话", repository.find("u2", s2)
                .orElseThrow(AssertionError::new).getSummary().getTitle());
    }

    /** 重新构造实例后按两层目录扫描，仍能正确恢复每个用户的索引与归属。 */
    @Test
    void restartScansPerUserDirectories() throws IOException {
        FileSessionRepository repository = open();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        repository.save("u1", session(s1, "alice 的会话"));
        repository.save("u2", session(s2, "bob 的会话"));

        FileSessionRepository restarted = open();

        assertEquals(List.of(s1), ids(restarted.list("u1")));
        assertEquals(List.of(s2), ids(restarted.list("u2")));
        assertTrue(restarted.find("u2", s1).isEmpty());
        assertEquals("alice 的会话", restarted.find("u1", s1)
                .orElseThrow(AssertionError::new).getSummary().getTitle());
    }

    /** 用其它用户身份删除别人的 ID 是空操作，不删除属主的文件与索引。 */
    @Test
    void deleteWithForeignUserKeepsOwnerFile() throws IOException {
        FileSessionRepository repository = open();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        repository.save("u1", session(s1, "alice 的会话"));
        repository.save("u2", session(s2, "bob 的会话"));

        repository.delete("u2", s1);

        assertTrue(Files.exists(root.resolve("u1").resolve(s1 + ".json")));
        assertTrue(repository.find("u1", s1).isPresent());
        assertEquals(List.of(s1), ids(repository.list("u1")));
        assertEquals(List.of(s1), ids(open().list("u1")));
    }

    /** 两个用户使用同一 UUID 时索引按 (userId, sessionId) 隔离，互不覆盖、互不影响删除。 */
    @Test
    void sameSessionIdIsIsolatedPerUser() throws IOException {
        FileSessionRepository repository = open();
        UUID id = UUID.randomUUID();
        repository.save("u1", session(id, "alice 的会话", "alice 的回答"));
        repository.save("u2", session(id, "bob 的会话", "bob 的回答"));

        assertEquals(List.of("alice 的会话"), titles(repository.list("u1")));
        assertEquals(List.of("bob 的会话"), titles(repository.list("u2")));
        assertEquals("alice 的回答", repository.find("u1", id)
                .orElseThrow(AssertionError::new).getTurns().get(0).getAnswer());
        assertEquals("bob 的回答", repository.find("u2", id)
                .orElseThrow(AssertionError::new).getTurns().get(0).getAnswer());

        repository.delete("u2", id);

        assertEquals("alice 的回答", repository.find("u1", id)
                .orElseThrow(AssertionError::new).getTurns().get(0).getAnswer());
        assertEquals(List.of("alice 的会话"), titles(repository.list("u1")));
        assertTrue(repository.find("u2", id).isEmpty());
        assertEquals(List.of("alice 的会话"), titles(open().list("u1")));
    }

    /** 文件落在 root/u1/<id>.json，且用户目录内不残留临时文件。 */
    @Test
    void saveWritesUnderUserDirectory() throws IOException {
        UUID s1 = UUID.randomUUID();

        open().save("u1", session(s1, "alice 的会话"));

        assertTrue(Files.exists(root.resolve("u1").resolve(s1 + ".json")));
        assertFalse(Files.exists(root.resolve(s1 + ".json")), "根目录不得残留旧布局的会话文件");
        try (java.util.stream.Stream<Path> entries = Files.list(root.resolve("u1"))) {
            assertEquals(List.of(s1 + ".json"), entries.map(path -> path.getFileName().toString())
                    .sorted().collect(Collectors.toList()));
        }
    }
}
