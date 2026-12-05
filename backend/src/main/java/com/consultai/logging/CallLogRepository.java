package com.consultai.logging;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence and filtered query operations for {@code llm_call_log}.
 */
@Repository
public class CallLogRepository {

    private final JdbcClient jdbcClient;

    public CallLogRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void insert(CallLogEntry entry) {
        jdbcClient.sql("""
                        INSERT INTO llm_call_log (
                            id, call_type, user_id, project_id, conversation_id, config_id,
                            model_name, protocol, prompt_tokens, completion_tokens,
                            latency_ms, status, error, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .param(entry.id())
                .param(entry.callType())
                .param(entry.userId())
                .param(entry.projectId())
                .param(entry.conversationId())
                .param(entry.configId())
                .param(entry.modelName())
                .param(entry.protocol())
                .param(entry.promptTokens())
                .param(entry.completionTokens())
                .param(entry.latencyMs())
                .param(entry.status())
                .param(entry.error())
                .param(entry.createdAt())
                .update();
    }

    private record WhereClause(String sql, List<Object> params) {
    }

    private WhereClause buildWhereClause(CallLogFilter filter) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (filter.userId() != null) {
            where.append(" AND l.user_id = ?");
            params.add(filter.userId());
        }
        if (filter.projectId() != null) {
            where.append(" AND l.project_id = ?");
            params.add(filter.projectId());
        }
        if (filter.configId() != null) {
            where.append(" AND l.config_id = ?");
            params.add(filter.configId());
        }
        if (filter.modelName() != null && !filter.modelName().isBlank()) {
            String escaped = filter.modelName().trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            where.append(" AND LOWER(l.model_name) LIKE ? ESCAPE '\\'");
            params.add("%" + escaped + "%");
        }
        if (filter.callType() != null && !filter.callType().isBlank()) {
            where.append(" AND l.call_type = ?");
            params.add(filter.callType());
        }
        if (filter.status() != null && !filter.status().isBlank()) {
            where.append(" AND l.status = ?");
            params.add(filter.status());
        }
        if (filter.from() != null) {
            where.append(" AND l.created_at >= ?");
            params.add(filter.from());
        }
        if (filter.to() != null) {
            where.append(" AND l.created_at <= ?");
            params.add(filter.to());
        }
        return new WhereClause(where.toString(), params);
    }

    public PageResponse<CallLogDto> search(CallLogFilter filter) {
        WhereClause whereClause = buildWhereClause(filter);
        String where = whereClause.sql();
        List<Object> params = whereClause.params();

        long total = jdbcClient.sql("SELECT COUNT(*) FROM llm_call_log l" + where)
                .params(params)
                .query(Long.class)
                .single();

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(filter.size());
        pageParams.add((long) filter.page() * filter.size());

        String selectSql = """
                SELECT l.id, l.call_type, l.user_id, u.username, l.project_id, p.name AS project_name,
                       l.conversation_id, l.config_id, c.name AS config_name,
                       l.model_name, l.protocol, l.prompt_tokens, l.completion_tokens,
                       l.latency_ms, l.status, l.error, l.created_at
                FROM llm_call_log l
                LEFT JOIN sys_user u ON u.id = l.user_id
                LEFT JOIN project p ON p.id = l.project_id
                LEFT JOIN llm_config c ON c.id = l.config_id
                """ + where + " \n" + """
                ORDER BY l.created_at DESC
                LIMIT ? OFFSET ?
                """;

        List<CallLogDto> items = jdbcClient.sql(selectSql)
                .params(pageParams)
                .query(this::mapDto)
                .list();

        return new PageResponse<>(items, total, filter.page(), filter.size());
    }

    public CallLogStatsDto stats(CallLogFilter filter) {
        WhereClause whereClause = buildWhereClause(filter);
        String sql = """
                SELECT COUNT(*) AS total_calls,
                       COUNT(*) FILTER (WHERE l.status = 'SUCCESS') AS success_calls,
                       COUNT(*) FILTER (WHERE l.status = 'TRUNCATED') AS truncated_calls,
                       COUNT(*) FILTER (WHERE l.status = 'FAILED') AS failed_calls,
                       COALESCE(SUM(l.prompt_tokens), 0) AS total_prompt_tokens,
                       COALESCE(SUM(l.completion_tokens), 0) AS total_completion_tokens,
                       COALESCE(ROUND(AVG(l.latency_ms)), 0) AS avg_latency_ms
                FROM llm_call_log l
                """ + whereClause.sql();

        return jdbcClient.sql(sql)
                .params(whereClause.params())
                .query((rs, rowNum) -> {
                    long total = rs.getLong("total_calls");
                    long success = rs.getLong("success_calls");
                    long truncated = rs.getLong("truncated_calls");
                    long failed = rs.getLong("failed_calls");
                    double rate = total == 0 ? 0.0 : Math.round((success * 1000.0) / total) / 10.0;
                    return new CallLogStatsDto(
                            total,
                            success,
                            truncated,
                            failed,
                            rate,
                            rs.getLong("total_prompt_tokens"),
                            rs.getLong("total_completion_tokens"),
                            rs.getLong("avg_latency_ms")
                    );
                })
                .single();
    }

    public Optional<CallLogDto> findById(UUID id) {
        return jdbcClient.sql("""
                        SELECT l.id, l.call_type, l.user_id, u.username, l.project_id, p.name AS project_name,
                               l.conversation_id, l.config_id, c.name AS config_name,
                               l.model_name, l.protocol, l.prompt_tokens, l.completion_tokens,
                               l.latency_ms, l.status, l.error, l.created_at
                        FROM llm_call_log l
                        LEFT JOIN sys_user u ON u.id = l.user_id
                        LEFT JOIN project p ON p.id = l.project_id
                        LEFT JOIN llm_config c ON c.id = l.config_id
                        WHERE l.id = ?
                        """)
                .param(id)
                .query(this::mapDto)
                .optional();
    }

    private CallLogDto mapDto(ResultSet rs, int rowNum) throws SQLException {
        return new CallLogDto(
                rs.getObject("id", UUID.class),
                rs.getString("call_type"),
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getObject("project_id", UUID.class),
                rs.getString("project_name"),
                rs.getObject("conversation_id", UUID.class),
                rs.getObject("config_id", UUID.class),
                rs.getString("config_name"),
                rs.getString("model_name"),
                rs.getString("protocol"),
                rs.getObject("prompt_tokens", Integer.class),
                rs.getObject("completion_tokens", Integer.class),
                rs.getLong("latency_ms"),
                rs.getString("status"),
                rs.getString("error"),
                rs.getObject("created_at", OffsetDateTime.class)
        );
    }
}
