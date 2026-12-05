package com.consultai.project;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence operations for {@code project}.
 */
@Repository
public class ProjectRepository {

    private static final TypeReference<Map<String, String>> BRANCH_MAP = new TypeReference<>() {};
    private static final TypeReference<List<QuickPromptItem>> QUICK_PROMPTS_TYPE = new TypeReference<>() {};
    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public ProjectRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    private static final String BASE_COLUMNS = """
            id, name, description, source_type, source_ref, git_branch, init_submodules,
            root_path, git_credential_enc, status, error_message,
            overview_status, overview_text, overview_error, llm_config_id,
            system_prompt, citation_visibility,
            deleted_at, created_at, updated_at, agent_max_iterations, submodule_branches,
            knowledge_notes, quick_prompts, access_scope, webhook_secret_enc
            """;

    public List<ProjectEntity> findAllActive() {
        return jdbcClient.sql("SELECT " + BASE_COLUMNS + """
                        FROM project
                        WHERE deleted_at IS NULL
                        ORDER BY created_at DESC
                        """)
                .query(this::mapRow)
                .list();
    }

    public List<ProjectEntity> findReadyForUsers() {
        return jdbcClient.sql("SELECT " + BASE_COLUMNS + """
                        FROM project
                        WHERE deleted_at IS NULL AND status = 'READY'
                        ORDER BY name ASC
                        """)
                .query(this::mapRow)
                .list();
    }

    public List<ProjectEntity> findReadyForUser(UUID userId) {
        return jdbcClient.sql("SELECT " + BASE_COLUMNS + """
                        FROM project
                        WHERE deleted_at IS NULL
                          AND status = 'READY'
                          AND (
                              access_scope = 'ALL'
                              OR EXISTS (
                                  SELECT 1 FROM project_member pm
                                  WHERE pm.project_id = project.id AND pm.user_id = ?
                              )
                          )
                        ORDER BY name ASC
                        """)
                .param(userId)
                .query(this::mapRow)
                .list();
    }

    public Optional<ProjectEntity> findActiveById(UUID id) {
        return jdbcClient.sql("SELECT " + BASE_COLUMNS + """
                        FROM project
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(id)
                .query(this::mapRow)
                .optional();
    }

    public Optional<ProjectEntity> findByIdIncludingDeleted(UUID id) {
        return jdbcClient.sql("SELECT " + BASE_COLUMNS + """
                        FROM project
                        WHERE id = ?
                        """)
                .param(id)
                .query(this::mapRow)
                .optional();
    }

    public boolean existsActiveByName(String name, UUID excludeId) {
        long count;
        if (excludeId == null) {
            count = jdbcClient.sql("SELECT COUNT(*) FROM project WHERE name = ? AND deleted_at IS NULL")
                    .param(name)
                    .query(Long.class)
                    .single();
        } else {
            count = jdbcClient.sql("SELECT COUNT(*) FROM project WHERE name = ? AND deleted_at IS NULL AND id <> ?")
                    .param(name)
                    .param(excludeId)
                    .query(Long.class)
                    .single();
        }
        return count > 0;
    }

    public void insert(ProjectEntity entity) {
        jdbcClient.sql("""
                        INSERT INTO project (
                            id, name, description, source_type, source_ref, git_branch, init_submodules,
                            root_path, git_credential_enc, status, error_message,
                            overview_status, overview_text, overview_error, llm_config_id,
                            system_prompt, citation_visibility,
                            deleted_at, created_at, updated_at, agent_max_iterations, submodule_branches,
                            knowledge_notes, quick_prompts, access_scope, webhook_secret_enc
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, CAST(? AS jsonb), ?, ?)
                        """)
                .param(entity.id())
                .param(entity.name())
                .param(entity.description())
                .param(entity.sourceType())
                .param(entity.sourceRef())
                .param(entity.gitBranch())
                .param(entity.initSubmodules())
                .param(entity.rootPath())
                .param(entity.gitCredentialEnc())
                .param(entity.status())
                .param(entity.errorMessage())
                .param(entity.overviewStatus())
                .param(entity.overviewText())
                .param(entity.overviewError())
                .param(entity.llmConfigId())
                .param(entity.systemPrompt())
                .param(entity.citationVisibility() != null ? entity.citationVisibility() : ProjectEntity.CITATION_ADMIN_ONLY)
                .param(entity.deletedAt())
                .param(entity.createdAt())
                .param(entity.updatedAt())
                .param(entity.agentMaxIterations())
                .param(encodeBranches(entity.submoduleBranches()))
                .param(entity.knowledgeNotes())
                .param(encodeQuickPrompts(entity.quickPrompts()))
                .param(entity.accessScope() != null ? entity.accessScope() : ProjectEntity.ACCESS_ALL)
                .param(entity.webhookSecretEnc())
                .update();
    }

    public void updateMetadata(
            UUID id,
            String name,
            String description,
            String gitBranch,
            boolean initSubmodules,
            byte[] gitCredentialEnc,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            Integer agentMaxIterations,
            Map<String, String> submoduleBranches,
            String knowledgeNotes,
            List<QuickPromptItem> quickPrompts,
            String accessScope
    ) {
        jdbcClient.sql("""
                        UPDATE project
                        SET name = ?, description = ?, git_branch = ?, init_submodules = ?,
                            git_credential_enc = ?, llm_config_id = ?,
                            system_prompt = ?, citation_visibility = ?, agent_max_iterations = ?,
                            submodule_branches = CAST(? AS jsonb),
                            knowledge_notes = ?, quick_prompts = CAST(? AS jsonb),
                            access_scope = ?, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(name)
                .param(description)
                .param(gitBranch)
                .param(initSubmodules)
                .param(gitCredentialEnc)
                .param(llmConfigId)
                .param(systemPrompt)
                .param(citationVisibility != null ? citationVisibility : ProjectEntity.CITATION_ADMIN_ONLY)
                .param(agentMaxIterations)
                .param(encodeBranches(submoduleBranches))
                .param(knowledgeNotes)
                .param(encodeQuickPrompts(quickPrompts))
                .param(accessScope != null ? accessScope : ProjectEntity.ACCESS_ALL)
                .param(id)
                .update();
    }

    public List<UUID> findMemberUserIds(UUID projectId) {
        return jdbcClient.sql("SELECT user_id FROM project_member WHERE project_id = ? ORDER BY created_at ASC")
                .param(projectId)
                .query(UUID.class)
                .list();
    }

    public Map<UUID, List<UUID>> findAllProjectMembers() {
        Map<UUID, List<UUID>> membersByProject = new LinkedHashMap<>();
        jdbcClient.sql("SELECT project_id, user_id FROM project_member ORDER BY created_at ASC")
                .query((rs, rowNum) -> new UUID[]{
                        rs.getObject("project_id", UUID.class),
                        rs.getObject("user_id", UUID.class)
                })
                .list()
                .forEach(pair -> membersByProject
                        .computeIfAbsent(pair[0], ignored -> new ArrayList<>())
                        .add(pair[1]));
        return membersByProject;
    }

    @Transactional
    public void replaceMembers(UUID projectId, List<UUID> userIds) {
        jdbcClient.sql("DELETE FROM project_member WHERE project_id = ?")
                .param(projectId)
                .update();
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        LinkedHashSet<UUID> uniqueIds = new LinkedHashSet<>();
        for (UUID uid : userIds) {
            if (uid != null) {
                uniqueIds.add(uid);
            }
        }
        for (UUID uid : uniqueIds) {
            jdbcClient.sql("""
                            INSERT INTO project_member (project_id, user_id)
                            VALUES (?, ?)
                            ON CONFLICT DO NOTHING
                            """)
                    .param(projectId)
                    .param(uid)
                    .update();
        }
    }

    public boolean isMember(UUID projectId, UUID userId) {
        if (projectId == null || userId == null) {
            return false;
        }
        long count = jdbcClient.sql("SELECT COUNT(*) FROM project_member WHERE project_id = ? AND user_id = ?")
                .param(projectId)
                .param(userId)
                .query(Long.class)
                .single();
        return count > 0;
    }

    public void updateWebhookSecret(UUID projectId, byte[] webhookSecretEnc) {
        jdbcClient.sql("""
                        UPDATE project
                        SET webhook_secret_enc = ?, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(webhookSecretEnc)
                .param(projectId)
                .update();
    }

    public void updateStatus(UUID id, String status, String errorMessage) {
        jdbcClient.sql("""
                        UPDATE project
                        SET status = ?, error_message = ?, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(status)
                .param(errorMessage)
                .param(id)
                .update();
    }

    public void updateStatusAndOverviewStatus(
            UUID id,
            String status,
            String errorMessage,
            String overviewStatus
    ) {
        jdbcClient.sql("""
                        UPDATE project
                        SET status = ?, error_message = ?, overview_status = ?, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(status)
                .param(errorMessage)
                .param(overviewStatus)
                .param(id)
                .update();
    }

    public void updateRootPathAndReady(
            UUID id,
            String rootPath,
            String sourceRef,
            String status,
            String errorMessage,
            String overviewStatus
    ) {
        jdbcClient.sql("""
                        UPDATE project
                        SET root_path = ?, source_ref = ?, status = ?, error_message = ?,
                            overview_status = ?, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(rootPath)
                .param(sourceRef)
                .param(status)
                .param(errorMessage)
                .param(overviewStatus)
                .param(id)
                .update();
    }

    public void updateOverview(UUID id, String overviewStatus, String overviewText, String overviewError) {
        jdbcClient.sql("""
                        UPDATE project
                        SET overview_status = ?, overview_text = ?, overview_error = ?, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(overviewStatus)
                .param(overviewText)
                .param(overviewError)
                .param(id)
                .update();
    }

    public void softDelete(UUID id) {
        jdbcClient.sql("""
                        UPDATE project
                        SET deleted_at = NOW(), llm_config_id = NULL, updated_at = NOW()
                        WHERE id = ? AND deleted_at IS NULL
                        """)
                .param(id)
                .update();
    }

    public int failInterruptedPreparing(String errorMessage) {
        return jdbcClient.sql("""
                        UPDATE project
                        SET status = 'FAILED', error_message = ?, updated_at = NOW()
                        WHERE deleted_at IS NULL AND status = 'PREPARING'
                        """)
                .param(errorMessage)
                .update();
    }

    public int failInterruptedAnalyzing(String overviewError) {
        return jdbcClient.sql("""
                        UPDATE project
                        SET overview_status = 'FAILED', overview_error = ?, updated_at = NOW()
                        WHERE deleted_at IS NULL AND overview_status = 'ANALYZING'
                        """)
                .param(overviewError)
                .update();
    }

    private String encodeBranches(Map<String, String> branches) {
        try {
            return objectMapper.writeValueAsString(branches);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("保存子模块分支配置失败", ex);
        }
    }

    private Map<String, String> decodeBranches(String json) throws SQLException {
        try {
            return objectMapper.readValue(json, BRANCH_MAP);
        } catch (JsonProcessingException ex) {
            throw new SQLException("读取子模块分支配置失败", ex);
        }
    }

    private String encodeQuickPrompts(List<QuickPromptItem> prompts) {
        try {
            return objectMapper.writeValueAsString(prompts != null ? prompts : List.of());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("保存快捷提问配置失败", ex);
        }
    }

    private List<QuickPromptItem> decodeQuickPrompts(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<QuickPromptItem> parsed = objectMapper.readValue(json, QUICK_PROMPTS_TYPE);
            return parsed != null ? parsed : List.of();
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private ProjectEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        String rawVisibility = rs.getString("citation_visibility");
        String rawAccessScope = rs.getString("access_scope");
        return new ProjectEntity(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("source_type"),
                rs.getString("source_ref"),
                rs.getString("git_branch"),
                rs.getBoolean("init_submodules"),
                rs.getString("root_path"),
                rs.getBytes("git_credential_enc"),
                rs.getString("status"),
                rs.getString("error_message"),
                rs.getString("overview_status"),
                rs.getString("overview_text"),
                rs.getString("overview_error"),
                rs.getObject("llm_config_id", UUID.class),
                rs.getString("system_prompt"),
                rawVisibility != null && !rawVisibility.isBlank() ? rawVisibility : ProjectEntity.CITATION_ADMIN_ONLY,
                rs.getObject("deleted_at", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getObject("agent_max_iterations", Integer.class),
                decodeBranches(rs.getString("submodule_branches")),
                rs.getString("knowledge_notes"),
                decodeQuickPrompts(rs.getString("quick_prompts")),
                rawAccessScope != null && !rawAccessScope.isBlank() ? rawAccessScope : ProjectEntity.ACCESS_ALL,
                rs.getBytes("webhook_secret_enc")
        );
    }
}
