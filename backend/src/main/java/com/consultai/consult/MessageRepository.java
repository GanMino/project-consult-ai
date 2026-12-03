package com.consultai.consult;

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
                        SELECT id, conversation_id, role, content, tool_trace, citations, created_at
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
                rs.getObject("created_at", OffsetDateTime.class)
        );
    }
}
