package com.consultai.project;

import com.consultai.common.AppException;
import com.consultai.config.AppProperties;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.llm.LlmConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@Testcontainers(disabledWithoutDocker = true)
class SubmoduleBranchPersistenceTest {
    @Container
    static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine").withNetwork(Network.SHARED);
    private static final ObjectMapper mapper = new ObjectMapper();
    private static final UUID legacyId = UUID.randomUUID();
    private static JdbcClient jdbc;
    private static ProjectRepository projects;

    @BeforeAll
    static void migrateExistingProject() {
        var ds = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
        Flyway.configure().dataSource(ds).target("9").load().migrate();
        jdbc = JdbcClient.create(ds);
        jdbc.sql("INSERT INTO project(id, name, source_type, status) VALUES (?, 'legacy', 'GIT', 'READY')")
                .param(legacyId).update();
        Flyway.configure().dataSource(ds).load().migrate();
        projects = new ProjectRepository(jdbc, mapper);
    }

    @Test
    void oldProjectGetsEmptyOverrides() {
        assertThat(jdbc.sql("SELECT submodule_branches = '{}'::jsonb FROM project WHERE id = ?")
                .param(legacyId).query(Boolean.class).single()).isTrue();
        assertThat(projects.findActiveById(legacyId).orElseThrow().submoduleBranches()).isEmpty();
    }

    @Test
    void createsEditsAndRefreshesWithPersistedBranchOverrides(@TempDir Path temp) {
        var worker = mock(ProjectAsyncWorker.class);
        var properties = new AppProperties();
        properties.setManagedDataDir(temp.toString());
        var service = new ProjectService(projects, new ProjectPathSandbox(), mock(ZipArchiveExtractor.class), worker,
                mock(LlmConfigService.class), mock(SecretCryptoService.class), mapper, properties);
        String name = "multiple-modules";
        String url = "https://example.org/code.git";
        var initial = Map.of("services/core", "release/1", "services/core/ui", "mobile");
        var created = service.createGitProject(mapper.convertValue(Map.of(
                "name", name, "gitUrl", url, "gitBranch", "master", "submoduleBranches", initial), CreateGitProjectRequest.class));
        UUID id = created.id();
        verify(worker).runGitCloneAsync(eq(id), eq(url), eq("master"), eq(true), isNull(), any(), any(), eq(initial));
        assertThat(service.getAdminProject(id).submoduleBranches()).isEqualTo(initial);
        projects.updateStatus(id, "READY", null);
        assertThat(projects.findAllActive()).filteredOn(project -> project.id().equals(id)).singleElement()
                .extracting(ProjectEntity::submoduleBranches).isEqualTo(initial);
        assertThat(projects.findReadyForUsers()).filteredOn(project -> project.id().equals(id)).singleElement()
                .extracting(ProjectEntity::submoduleBranches).isEqualTo(initial);

        var changed = Map.of("services/core", "release/2", "libs/common", "features/中文");
        var updated = service.updateProject(id, mapper.convertValue(Map.of(
                "name", name, "gitBranch", "master", "submoduleBranches", changed), UpdateProjectRequest.class));
        assertThat(updated.gitBranch()).isEqualTo("master");
        assertThat(updated.submoduleBranches()).isEqualTo(changed);
        var olderClient = mapper.convertValue(Map.of("name", name, "gitBranch", "master"), UpdateProjectRequest.class);
        assertThat(service.updateProject(id, olderClient).submoduleBranches()).isEqualTo(changed);

        var invalid = mapper.convertValue(Map.of("name", name, "gitBranch", "master",
                "submoduleBranches", Map.of("../outside", "main")), UpdateProjectRequest.class);
        assertThatThrownBy(() -> service.updateProject(id, invalid)).isInstanceOf(AppException.class)
                .extracting("code").isEqualTo("INVALID_SUBMODULE_BRANCH");
        service.refreshProject(id);
        verify(worker).runGitPullAsync(eq(id), eq(url), eq("master"), eq(true), isNull(), any(), any(), eq(changed));

        var cleared = mapper.convertValue(Map.of("name", name, "gitBranch", "master", "submoduleBranches", Map.of()),
                UpdateProjectRequest.class);
        service.updateProject(id, cleared);
        assertThat(projects.findByIdIncludingDeleted(id).orElseThrow().submoduleBranches()).isEmpty();
    }
}
