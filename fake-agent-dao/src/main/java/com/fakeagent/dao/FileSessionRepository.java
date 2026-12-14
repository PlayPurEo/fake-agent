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

/** One application instance owns the directory. Only committed summaries are kept in memory. */
public class FileSessionRepository {
    private final Path directory;
    private final ObjectMapper mapper;
    private final Map<UUID, SessionSummary> index = new ConcurrentHashMap<>();

    public FileSessionRepository(Path directory, ObjectMapper mapper) throws IOException {
        this.directory = Files.createDirectories(directory);
        this.mapper = mapper;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                SessionSummary summary = readSummary(file);
                index.put(summary.getSessionId(), summary);
            }
        }
    }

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

    public List<SessionSummary> list() {
        return index.values().stream()
                .sorted(Comparator.comparingLong(SessionSummary::getUpdatedAt).reversed()
                        .thenComparing(SessionSummary::getSessionId))
                .collect(Collectors.toList());
    }

    public Optional<ChatSession> find(UUID id) throws IOException {
        if (!index.containsKey(id)) {
            return Optional.empty();
        }
        return Optional.of(mapper.readValue(path(id).toFile(), ChatSession.class));
    }

    public void save(ChatSession session) throws IOException {
        SessionSummary summary = session.getSummary();
        Path temp = Files.createTempFile(directory, ".turn-", ".tmp");
        try {
            mapper.writeValue(temp.toFile(), session);
            Files.move(temp, path(summary.getSessionId()), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            index.put(summary.getSessionId(), summary);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public void delete(UUID id) throws IOException {
        Files.deleteIfExists(path(id));
        index.remove(id);
    }

    private Path path(UUID id) {
        return directory.resolve(id + ".json");
    }
}
