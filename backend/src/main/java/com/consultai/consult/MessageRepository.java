package com.consultai.consult;

import com.consultai.common.AppException;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * JDBC persistence operations for {@code message}, serializing {@code tool_trace} and {@code citations} as JSONB.
 */
@Repository
public class MessageRepository {

    private static final TypeReference<List<ToolTraceItem>> TOOL_TRACE_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<FileCitation>> CITATIONS_TYPE = new TypeReference<>() {};

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public MessageRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    public List<MessageEntity> findByConversationId(UUID conversationId) {
        return jdbcClient.sql("""
                        SELECT id, conversation_id, role, content, tool_trace, citations, finish_reason, source_revision, created_at, related_projects,
                               (SELECT jsonb_agg(jsonb_build_object('id', a.id, 'name', a.name, 'mediaType', a.media_type)
                                       ORDER BY a.ordinal) FROM message_attachment a WHERE a.message_id = message.id) AS attachments
                        FROM message
                        WHERE conversation_id = ?
                        ORDER BY created_at ASC
                        """)
                .param(conversationId)
                .query(this::mapRow)
                .list();
    }

    public void insert(
            UUID id,
            UUID conversationId,
            String role,
            String content,
            List<ToolTraceItem> toolTrace,
            List<FileCitation> citations,
            OffsetDateTime createdAt
    ) {
        jdbcClient.sql("""
                        INSERT INTO message (id, conversation_id, role, content, tool_trace, citations, created_at)
                        VALUES (?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)
                        """)
                .param(id)
                .param(conversationId)
                .param(role)
                .param(content)
                .param(toJson(toolTrace))
                .param(toJson(citations))
                .param(createdAt)
                .update();
    }

    public void saveAnswer(UUID id, UUID conversationId, ConsultAgentEngine.AgentRunResult result,
            String finishReason, String sourceRevision, boolean continuation, List<UUID> related) {
        if (continuation) {
            jdbcClient.sql("UPDATE message SET content = ?, finish_reason = ? WHERE id = ? AND conversation_id = ?")
                    .param(result.answerText()).param(finishReason).param(id).param(conversationId).update();
        } else {
            jdbcClient.sql("""
                    INSERT INTO message(id, conversation_id, role, content, tool_trace, citations, finish_reason, source_revision, related_projects)
                    VALUES (?, ?, 'assistant', ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, CAST(? AS uuid[]))
                    """).param(id).param(conversationId).param(result.answerText()).param(toJson(result.toolTrace()))
                    .param(toJson(result.citations())).param(finishReason).param(sourceRevision).param(uuidArray(related)).update();
        }
    }

    @Transactional
    public void insertScopedQuestion(UUID id, UUID conversationId, String question, List<ChatAttachment> files,
            List<UUID> related) {
        jdbcClient.sql("UPDATE conversation SET related_projects = CAST(? AS uuid[]) WHERE id = ?")
                .param(uuidArray(related)).param(conversationId).update();
        insertWithAttachments(id, conversationId, question, files == null ? List.of() : files);
    }

    @Transactional
    public void insertWithAttachments(UUID id, UUID conversationId, String question, List<ChatAttachment> files) {
        insert(id, conversationId, "user", question, null, null, OffsetDateTime.now());
        for (int i = 0; i < files.size(); i++) {
            ChatAttachment file = files.get(i);
            jdbcClient.sql("""
                    INSERT INTO message_attachment(id, message_id, ordinal, name, media_type, data)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """).param(i == 0 ? id : UUID.randomUUID()).param(id).param(i)
                    .param(file.name()).param(file.info().mediaType()).param(file.data()).update();
        }
    }

    public long countTodayUserQuestions(UUID userId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM message m
                        JOIN conversation c ON c.id = m.conversation_id
                        WHERE c.user_id = ?
                          AND m.role = 'user'
                          AND m.created_at >= date_trunc('day', NOW() AT TIME ZONE 'UTC')
                        """)
                .param(userId)
                .query(Long.class)
                .single();
    }

    public ChatAttachment attachment(UUID conversationId, UUID attachmentId) {
        return attachment(conversationId, null, attachmentId);
    }

    public ChatAttachment attachment(UUID conversationId, UUID messageId, UUID attachmentId) {
        String sql = """
                SELECT a.name, a.data FROM message_attachment a JOIN message m ON m.id=a.message_id
                WHERE m.conversation_id=? AND a.id=?
                """ + (messageId == null ? "" : " AND m.id=?");
        var query = jdbcClient.sql(sql).param(conversationId).param(attachmentId);
        if (messageId != null) query = query.param(messageId);
        return query.query((rs, row) -> new ChatAttachment(rs.getString(1), rs.getBytes(2))).optional()
                .orElseThrow(() -> AppException.notFound("ATTACHMENT_NOT_FOUND", "附件不存在"));
    }

    private static String uuidArray(List<UUID> ids) {
        return "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}";
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize message metadata JSONB", ex);
        }
    }

    private <T> List<T> fromJson(String raw, TypeReference<List<T>> typeRef) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, typeRef);
        } catch (Exception ex) {
            return null;
        }
    }

    private MessageEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new MessageEntity(
                rs.getObject("id", UUID.class),
                rs.getObject("conversation_id", UUID.class),
                rs.getString("role"),
                rs.getString("content"),
                fromJson(rs.getString("tool_trace"), TOOL_TRACE_TYPE),
                fromJson(rs.getString("citations"), CITATIONS_TYPE),
                rs.getString("finish_reason"),
                rs.getString("source_revision"),
                rs.getObject("created_at", OffsetDateTime.class),
                fromJson(rs.getString("attachments"), new TypeReference<List<ChatAttachment.Info>>() {}),
                List.of((UUID[]) rs.getArray("related_projects").getArray())
        );
    }
}
