package com.consultai.llm;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class LlmConfigRepository {

    private final JdbcClient jdbcClient;

    public LlmConfigRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<LlmConfigEntity> findAll() {
        return jdbcClient.sql("""
                        SELECT id, name, protocol, base_url, api_key_enc, model_name,
                               temperature, max_tokens, is_default, enabled, created_at, vision_status
                        FROM llm_config
                        ORDER BY is_default DESC, created_at DESC
                        """)
                .query(this::mapRow)
                .list();
    }

    public Optional<LlmConfigEntity> findById(UUID id) {
        return jdbcClient.sql("""
                        SELECT id, name, protocol, base_url, api_key_enc, model_name,
                               temperature, max_tokens, is_default, enabled, created_at, vision_status
                        FROM llm_config
                        WHERE id = ?
                        """)
                .param(id)
                .query(this::mapRow)
                .optional();
    }

    public Optional<LlmConfigEntity> findDefaultEnabled() {
        return jdbcClient.sql("""
                        SELECT id, name, protocol, base_url, api_key_enc, model_name,
                               temperature, max_tokens, is_default, enabled, created_at, vision_status
                        FROM llm_config
                        WHERE is_default = TRUE AND enabled = TRUE
                        LIMIT 1
                        """)
                .query(this::mapRow)
                .optional();
    }

    public void insert(LlmConfigEntity entity) {
        jdbcClient.sql("""
                        INSERT INTO llm_config (
                            id, name, protocol, base_url, api_key_enc, model_name,
                            temperature, max_tokens, is_default, enabled, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .param(entity.id())
                .param(entity.name())
                .param(entity.protocol())
                .param(entity.baseUrl())
                .param(entity.apiKeyEnc())
                .param(entity.modelName())
                .param(entity.temperature())
                .param(entity.maxTokens())
                .param(entity.isDefault())
                .param(entity.enabled())
                .param(entity.createdAt())
                .update();
    }

    public String update(LlmConfigEntity entity) {
        return jdbcClient.sql("""
                        UPDATE llm_config
                        SET name = ?, protocol = ?, base_url = ?, api_key_enc = ?, model_name = ?,
                            temperature = ?, max_tokens = ?, is_default = ?, enabled = ?,
                            vision_status = CASE WHEN protocol IS NOT DISTINCT FROM ? AND base_url IS NOT DISTINCT FROM ?
                                AND model_name = ? AND api_key_enc = ? THEN vision_status ELSE 'UNKNOWN' END
                        WHERE id = ? RETURNING vision_status
                        """)
                .param(entity.name())
                .param(entity.protocol())
                .param(entity.baseUrl())
                .param(entity.apiKeyEnc())
                .param(entity.modelName())
                .param(entity.temperature())
                .param(entity.maxTokens())
                .param(entity.isDefault())
                .param(entity.enabled())
                .param(entity.protocol()).param(entity.baseUrl()).param(entity.modelName()).param(entity.apiKeyEnc())
                .param(entity.id())
                .query(String.class).single();
    }

    public int recordVision(LlmConfigEntity tested, String status) {
        return jdbcClient.sql("""
                UPDATE llm_config SET vision_status=? WHERE id=? AND protocol=? AND base_url IS NOT DISTINCT FROM ?
                AND model_name=? AND api_key_enc=?
                """).param(status).param(tested.id()).param(tested.protocol()).param(tested.baseUrl())
                .param(tested.modelName()).param(tested.apiKeyEnc()).update();
    }

    public void clearDefault() {
        jdbcClient.sql("UPDATE llm_config SET is_default = FALSE WHERE is_default = TRUE")
                .update();
    }

    public void setDefault(UUID id) {
        jdbcClient.sql("UPDATE llm_config SET is_default = TRUE WHERE id = ?")
                .param(id)
                .update();
    }

    public void updateEnabled(UUID id, boolean enabled) {
        jdbcClient.sql("UPDATE llm_config SET enabled = ? WHERE id = ?")
                .param(enabled)
                .param(id)
                .update();
    }

    public void deleteById(UUID id) {
        jdbcClient.sql("DELETE FROM llm_config WHERE id = ?")
                .param(id)
                .update();
    }

    public long countBoundProjects(UUID configId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM project
                        WHERE llm_config_id = ? AND deleted_at IS NULL
                        """)
                .param(configId)
                .query(Long.class)
                .single();
    }

    private LlmConfigEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new LlmConfigEntity(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("protocol"),
                rs.getString("base_url"),
                rs.getBytes("api_key_enc"),
                rs.getString("model_name"),
                rs.getObject("temperature", Double.class),
                rs.getObject("max_tokens", Integer.class),
                rs.getBoolean("is_default"),
                rs.getBoolean("enabled"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("vision_status")
        );
    }
}
