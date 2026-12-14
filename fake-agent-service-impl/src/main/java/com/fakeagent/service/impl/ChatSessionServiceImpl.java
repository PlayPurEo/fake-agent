package com.fakeagent.service.impl;

import com.fakeagent.config.AuthContext;
import com.fakeagent.dao.FileSessionRepository;
import com.fakeagent.model.dto.ChatRequest;
import com.fakeagent.model.dto.ChatSession;
import com.fakeagent.model.dto.ChatTurn;
import com.fakeagent.model.dto.SessionSummary;
import com.fakeagent.model.llm.LlmChunk;
import com.fakeagent.model.llm.OpenAiChatRequest;
import com.fakeagent.service.ChatSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ChatSessionServiceImpl implements ChatSessionService {

    private static final int MAX_CONTEXT_TURNS = 20;

    private static final int MAX_HISTORY_CHARS = 32000;

    /** 生成中的会话互斥锁，key 为 {@code userId + ":" + id}，避免跨用户同 ID 互相阻塞。 */
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    @Autowired
    private ObjectMapper mapper;

    @Value("${fake-agent.chat.directory:${user.home}/.fake-agent/sessions}")
    private String directory;

    private FileSessionRepository repository;

    /** 打开会话根目录并初始化按用户分目录的文件仓储。 */
    @PostConstruct
    void initialize() throws IOException {
        repository = new FileSessionRepository(Path.of(directory), mapper);
    }

    @Override
    public Mono<List<SessionSummary>> list() {
        return AuthContext.currentUserId().map(repository::list);
    }

    @Override
    public Mono<ChatSession> find(UUID id) {
        return AuthContext.currentUserId()
                .flatMap(userId -> Mono.fromCallable(() -> repository.find(userId, id).orElseThrow(() ->
                                new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown chat session")))
                        .subscribeOn(Schedulers.boundedElastic()));
    }

    @Override
    public Mono<Void> delete(UUID id) {
        return AuthContext.currentUserId()
                .flatMap(userId -> Mono.<Void>fromRunnable(() -> {
                    if (active.contains(lockKey(userId, id))) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "Session is generating");
                    }
                    try {
                        repository.delete(userId, id);
                    } catch (IOException e) {
                        throw new IllegalStateException("Failed to delete chat session", e);
                    }
                }).subscribeOn(Schedulers.boundedElastic()).then());
    }

    /**
     * 以当前用户身份流式生成一轮回答，并在正常结束时提交落盘。
     *
     * <p>身份从 {@code AuthContext.currentUserId()} 读取，锁 key 为
     * {@code userId + ":" + id}；{@code Flux.using} 保证锁在正常完成（commit 的 finally）
     * 与取消/出错（cleanup 回调）两条路径上各释放一次，{@code AtomicBoolean finalized}
     * 确保只执行一次。
     */
    Flux<LlmChunk> streamTurn(ChatRequest request,
                              Function<List<OpenAiChatRequest.Message>, Flux<LlmChunk>> generate) {
        UUID id = request.getSessionId();
        return AuthContext.currentUserId().flatMapMany(userId -> {
            String key = lockKey(userId, id);
            return Flux.using(() -> {
                if (!active.add(key)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Session already generating");
                }
                return new AtomicBoolean();
            }, finalized -> Mono.fromCallable(() -> repository.find(userId, id)
                            .orElseGet(() -> newSession(request)))
                    .subscribeOn(Schedulers.boundedElastic())
                    .flatMapMany(session -> {
                        StringBuilder answer = new StringBuilder();
                        long start = System.currentTimeMillis();
                        return generate.apply(history(session.getTurns()))
                                .doOnNext(chunk -> {
                                    if ("message".equals(chunk.getType())) {
                                        answer.append(chunk.getText());
                                    }
                                })
                                .concatWith(Mono.fromCallable(() -> {
                                    if (finalized.compareAndSet(false, true)) {
                                        // A cancellation during the file write must not release the session early.
                                        try {
                                            commit(userId, session, request, answer.toString(), start);
                                        } finally {
                                            active.remove(key);
                                        }
                                    }
                                    return true;
                                }).subscribeOn(Schedulers.boundedElastic()).then(Mono.<LlmChunk>empty()));
                    }), finalized -> {
                if (finalized.compareAndSet(false, true)) {
                    active.remove(key);
                }
            });
        });
    }

    /** 追加一轮问答并原子写入当前用户目录；在正常完成路径的 finally 中由调用方释放锁。 */
    private void commit(String userId, ChatSession session, ChatRequest request,
                        String answer, long start) throws IOException {
        if (answer.isEmpty()) {
            throw new IllegalStateException("Model returned no answer");
        }
        long now = System.currentTimeMillis();
        session.getTurns().add(ChatTurn.builder().prompt(request.getPrompt())
                .image(request.getImage()).answer(answer).timestamp(now)
                .durationSeconds(Math.max(1, (now - start) / 1000)).build());
        session.getSummary().setUpdatedAt(now);
        repository.save(userId, session);
    }

    /** 复合锁 key：同一会话 ID 在不同用户下互不阻塞。 */
    private String lockKey(String userId, UUID id) {
        return userId + ":" + id;
    }

    private ChatSession newSession(ChatRequest request) {
        String text = request.getPrompt() == null ? "" : request.getPrompt().strip().replaceAll("\\s+", " ");
        String title = text.isEmpty() ? "图片聊天" : text.substring(0,
                text.offsetByCodePoints(0, Math.min(40, text.codePointCount(0, text.length()))));
        SessionSummary summary = SessionSummary.builder().sessionId(request.getSessionId()).title(title).build();
        return ChatSession.builder().summary(summary).turns(new ArrayList<>()).build();
    }

    private List<OpenAiChatRequest.Message> history(List<ChatTurn> turns) {
        int first = turns.size();
        long chars = 0;
        while (first > 0 && turns.size() - first < MAX_CONTEXT_TURNS) {
            ChatTurn turn = turns.get(first - 1);
            chars += userText(turn).length() + (long) turn.getAnswer().length();
            if (chars > MAX_HISTORY_CHARS) break;
            first--;
        }
        List<OpenAiChatRequest.Message> messages = new ArrayList<>();
        for (ChatTurn turn : turns.subList(first, turns.size())) {
            messages.add(OpenAiChatRequest.Message.builder().role("user").content(userText(turn)).build());
            messages.add(OpenAiChatRequest.Message.builder().role("assistant").content(turn.getAnswer()).build());
        }
        return messages;
    }

    private String userText(ChatTurn turn) {
        String prompt = turn.getPrompt() == null ? "" : turn.getPrompt();
        return turn.getImage() == null ? prompt : "[图片] " + prompt;
    }
}
