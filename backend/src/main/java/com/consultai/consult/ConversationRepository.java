package com.consultai.consult;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence operations for {@code conversation} with strict user ownership filters.
 */
@Repository
public class ConversationRepository {

    private final JdbcClient jdbcClient;

    public ConversationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<ConversationEntity> findByUser(UUID userId, UUID projectId) {
        if (projectId == null) {
            return jdbcClient.sql("""
                            SELECT c.id, c.user_id, c.project_id, p.name AS project_name,
                                   (p.deleted_at IS NOT NULL) AS project_deleted,
                                   p.citation_visibility AS project_citation_visibility,
                                   c.title, c.created_at, c.related_projects
                            FROM conversation c
                            JOIN project p ON p.id = c.project_id
                            WHERE c.user_id = ?
                            ORDER BY c.created_at DESC
                            """)
                    .param(userId)
                    .query(this::mapRow)
                    .list();
        }
        return jdbcClient.sql("""
                        SELECT c.id, c.user_id, c.project_id, p.name AS project_name,
                               (p.deleted_at IS NOT NULL) AS project_deleted,
                               p.citation_visibility AS project_citation_visibility,
                               c.title, c.created_at, c.related_projects
                        FROM conversation c
                        JOIN project p ON p.id = c.project_id
                        WHERE c.user_id = ? AND c.project_id = ?
                        ORDER BY c.created_at DESC
                        """)
                .param(userId)
                .param(projectId)
                .query(this::mapRow)
                .list();
    }

    public Optional<ConversationEntity> findByIdAndUser(UUID id, UUID userId) {
        return jdbcClient.sql("""
                        SELECT c.id, c.user_id, c.project_id, p.name AS project_name,
                               (p.deleted_at IS NOT NULL) AS project_deleted,
                               p.citation_visibility AS project_citation_visibility,
                               c.title, c.created_at, c.related_projects
                        FROM conversation c
                        JOIN project p ON p.id = c.project_id
                        WHERE c.id = ? AND c.user_id = ?
                        """)
                .param(id)
                .param(userId)
                .query(this::mapRow)
                .optional();
    }

    public void insert(UUID id, UUID userId, UUID projectId, String title, OffsetDateTime createdAt) {
        jdbcClient.sql("""
                        INSERT INTO conversation (id, user_id, project_id, title, created_at)
                        VALUES (?, ?, ?, ?, ?)
                        """)
                .param(id)
                .param(userId)
                .param(projectId)
                .param(title)
                .param(createdAt)
                .update();
    }

    public void updateTitle(UUID id, String title) {
        jdbcClient.sql("UPDATE conversation SET title = ? WHERE id = ?")
                .param(title)
                .param(id)
                .update();
    }

    public int deleteByIdAndUser(UUID id, UUID userId) {
        return jdbcClient.sql("DELETE FROM conversation WHERE id = ? AND user_id = ?")
                .param(id)
                .param(userId)
                .update();
    }

    private ConversationEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ConversationEntity(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("project_id", UUID.class),
                rs.getString("project_name"),
                rs.getBoolean("project_deleted"),
                rs.getString("project_citation_visibility"),
                rs.getString("title"),
                rs.getObject("created_at", OffsetDateTime.class),
                List.of((UUID[]) rs.getArray("related_projects").getArray())
        );
    }
}
