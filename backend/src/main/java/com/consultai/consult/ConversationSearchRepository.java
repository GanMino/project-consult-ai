package com.consultai.consult;

import com.consultai.project.ProjectEntity;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ConversationSearchRepository {
    public record Hit(ConversationDto conversation, UUID messageId, String field, String excerpt) {}

    private final JdbcClient jdbc;

    public ConversationSearchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Hit> find(UUID userId, String role, UUID projectId, String keyword,
                          OffsetDateTime before, UUID beforeId, int limit) {
        // Latest matching message per conversation. References, tool traces and attachment bytes never enter the search.
        var statement = jdbc.sql("""
                SELECT c.related_projects, c.id, c.title, c.created_at, p.name, p.deleted_at IS NOT NULL AS deleted,
                       p.citation_visibility, hit.message_id, coalesce(hit.field, 'title') AS field,
                       coalesce(hit.excerpt, c.title) AS excerpt
                FROM conversation c
                JOIN project p ON p.id = c.project_id
                LEFT JOIN LATERAL (
                    SELECT m.id AS message_id,
                           CASE WHEN a.name IS NOT NULL THEN 'attachment' ELSE m.role END AS field,
                           coalesce(a.name, substring(body.visible FROM greatest(1, pos.n - 30)
                                                             FOR char_length(:keyword) + 78)) AS excerpt
                    FROM message m
                    CROSS JOIN LATERAL (SELECT CASE WHEN m.role = 'assistant' AND lower(m.content) LIKE '%<think>%'
                        THEN regexp_replace(m.content, '<think>.*?(</think>|$)', '', 'gis')
                        ELSE m.content END AS visible) body
                    CROSS JOIN LATERAL (SELECT strpos(lower(body.visible), lower(:keyword)) AS n) pos
                    LEFT JOIN LATERAL (
                        SELECT f.name FROM message_attachment f
                        WHERE f.message_id = m.id AND strpos(lower(f.name), lower(:keyword)) > 0
                        ORDER BY f.ordinal LIMIT 1
                    ) a ON true
                    WHERE m.conversation_id = c.id AND m.role IN ('user','assistant')
                      AND (pos.n > 0 OR a.name IS NOT NULL)
                    ORDER BY m.created_at DESC, m.id DESC LIMIT 1
                ) hit ON true
                WHERE c.user_id = :userId AND c.project_id = :projectId
                  AND (strpos(lower(c.title), lower(:keyword)) > 0 OR hit.message_id IS NOT NULL)
                """ + (before == null ? "" : " AND (c.created_at, c.id) < (:before, :beforeId)")
                + " ORDER BY c.created_at DESC, c.id DESC LIMIT :limit")
                .param("userId", userId).param("projectId", projectId)
                .param("keyword", keyword).param("limit", limit);
        if (before != null) {
            statement = statement.param("before", before).param("beforeId", beforeId);
        }
        return statement.query((rs, row) -> new Hit(
                new ConversationDto(rs.getObject("id", UUID.class), projectId, rs.getString("name"),
                        rs.getBoolean("deleted"), ProjectEntity.allowsCodeLocations(rs.getString("citation_visibility"), role),
                        rs.getString("title"), rs.getObject("created_at", OffsetDateTime.class), List.of((UUID[]) rs.getArray("related_projects").getArray())),
                rs.getObject("message_id", UUID.class), rs.getString("field"), rs.getString("excerpt"))).list();
    }
}
