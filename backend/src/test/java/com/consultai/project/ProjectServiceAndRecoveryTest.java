package com.consultai.project;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.common.AppException;
import com.consultai.config.AppProperties;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.llm.LlmConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectServiceAndRecoveryTest {

    private static final String TEST_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @TempDir
    Path tempDir;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectAsyncWorker asyncWorker;

    @Mock
    private LlmConfigService llmConfigService;

    private AppProperties properties;
    private ProjectService projectService;
    private ProjectPathSandbox sandbox;

    @BeforeEach
    void setUp() {
        sandbox = new ProjectPathSandbox();
        properties = new AppProperties();
        properties.setSecretKey(TEST_KEY);
        properties.setManagedDataDir(tempDir.resolve("managed").toString());
        properties.setZipMaxUncompressedBytes(10 * 1024 * 1024);
        properties.setZipMaxEntries(1000);

        ZipArchiveExtractor zipExtractor = new ZipArchiveExtractor(properties, sandbox);
        SecretCryptoService cryptoService = new SecretCryptoService(properties);
        projectService = new ProjectService(
                projectRepository,
                sandbox,
                zipExtractor,
                asyncWorker,
                llmConfigService,
                cryptoService,
                new ObjectMapper(),
                properties
        );
    }

    @Test
    void dirIngestionRespectsHostDirCapabilityAndPreservesHostFilesOnSoftDelete() throws Exception {
        assertThat(projectService.getCapabilities().hostDirEnabled()).isFalse();
        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("demo", null, "repo-a", null, null, null, null)
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("HOST_DIR_DISABLED");

        Path hostRoot = Files.createDirectories(tempDir.resolve("host-projects"));
        Path repoA = Files.createDirectories(hostRoot.resolve("repo-a"));
        Path marker = Files.writeString(repoA.resolve("Main.java"), "class Main {}");
        properties.setHostProjectsRoot(hostRoot.toString());

        AdminProjectDto created = projectService.createDirProject(
                new CreateDirProjectRequest("demo-dir", "local demo", "repo-a", null, "使用业务术语回答", null, null)
        );
        assertThat(created.status()).isEqualTo("READY");
        assertThat(created.overviewStatus()).isEqualTo("ANALYZING");
        assertThat(created.systemPrompt()).isEqualTo("使用业务术语回答");
        assertThat(created.citationVisibility()).isEqualTo(ProjectEntity.CITATION_ADMIN_ONLY);
        verify(asyncWorker).runOverviewAsync(eq(created.id()), eq(repoA.toRealPath()), eq(null));

        ProjectEntity stored = new ProjectEntity(
                created.id(), "demo-dir", null, "DIR", "repo-a", null, true,
                repoA.toRealPath().toString(), null, "READY", null, "READY", "ok", null,
                null, "使用业务术语回答", ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC), null, Map.of()
        );
        when(projectRepository.findActiveById(created.id())).thenReturn(Optional.of(stored));

        projectService.softDelete(created.id());
        verify(projectRepository).softDelete(created.id());
        assertThat(marker).exists();
    }

    @Test
    void zipRefreshSwitchesVersionDirectoryAtomicallyAndSoftDeleteCleansManagedFiles() throws Exception {
        UUID projectId = UUID.randomUUID();
        Path oldDir = Files.createDirectories(tempDir.resolve("managed/" + projectId + "/v1"));
        Files.writeString(oldDir.resolve("old.txt"), "v1");

        ProjectEntity existing = new ProjectEntity(
                projectId, "zip-proj", null, "ZIP", "v1.zip", null, true,
                oldDir.toString(), null, "READY", null, "READY", "ok", null,
                null, null, ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC), null, Map.of()
        );
        when(projectRepository.findActiveById(projectId)).thenReturn(Optional.of(existing));

        byte[] newZipBytes = createZipBytes("new.txt", "v2");
        MockMultipartFile file = new MockMultipartFile("file", "v2.zip", "application/zip", newZipBytes);
        projectService.refreshZipProject(projectId, file);

        ArgumentCaptor<String> rootCaptor = ArgumentCaptor.forClass(String.class);
        verify(projectRepository).updateRootPathAndReady(
                eq(projectId), rootCaptor.capture(), eq("v2.zip"), eq("READY"), eq(null), eq("ANALYZING")
        );
        Path newDir = Path.of(rootCaptor.getValue());
        assertThat(newDir).isNotEqualTo(oldDir);
        assertThat(newDir.resolve("new.txt")).exists();
        assertThat(oldDir).doesNotExist();

        projectService.softDelete(projectId);
        verify(projectRepository).softDelete(projectId);
        assertThat(tempDir.resolve("managed/" + projectId)).doesNotExist();
    }

    @Test
    void startupRecoveryMarksPreparingAndAnalyzingProjectsAsFailed() {
        when(projectRepository.failInterruptedPreparing(any())).thenReturn(1);
        when(projectRepository.failInterruptedAnalyzing(any())).thenReturn(2);

        ProjectStartupRecovery recovery = new ProjectStartupRecovery(projectRepository);
        recovery.recoverInterruptedProjects();

        verify(projectRepository).failInterruptedPreparing(ProjectStartupRecovery.INTERRUPTED_PREPARING_MSG);
        verify(projectRepository).failInterruptedAnalyzing(ProjectStartupRecovery.INTERRUPTED_ANALYZING_MSG);
    }

    @Test
    void validatesSystemPromptAndCitationVisibilityPolicy() throws Exception {
        Path hostRoot = Files.createDirectories(tempDir.resolve("host-policy"));
        Files.createDirectories(hostRoot.resolve("repo-b"));
        properties.setHostProjectsRoot(hostRoot.toString());

        String tooLongPrompt = "x".repeat(8001);
        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("p1", null, "repo-b", null, tooLongPrompt, "ADMIN_ONLY", null)
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_SYSTEM_PROMPT");

        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("p2", null, "repo-b", null, null, "PUBLIC", null)
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_CITATION_VISIBILITY");

        UUID pid = UUID.randomUUID();
        ProjectEntity existing = new ProjectEntity(
                pid, "p3", null, "ZIP", "p3.zip", null, true,
                "/tmp/p3", null, "READY", null, "READY", "ok", null,
                null, "old", ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC), null, Map.of()
        );
        when(projectRepository.findActiveById(pid)).thenReturn(Optional.of(existing));

        projectService.updateProject(pid, new UpdateProjectRequest(
                "p3", "desc", null, null, null, null, null, null, "  新全局约束  ", "all", 50, null
        ));

        verify(projectRepository).updateMetadata(
                eq(pid), eq("p3"), eq("desc"), eq(null), eq(true), eq(null), eq(null),
                eq("新全局约束"), eq("ALL"), eq(50), eq(Map.of()), eq(null), eq(List.of()),
                eq(ProjectEntity.ACCESS_ALL)
        );
    }

    @Test
    void validatesAndPersistsKnowledgeNotesAndQuickPrompts() throws Exception {
        Path hostRoot = Files.createDirectories(tempDir.resolve("host-knowledge"));
        Files.createDirectories(hostRoot.resolve("repo-k"));
        properties.setHostProjectsRoot(hostRoot.toString());

        String tooLongKnowledge = "k".repeat(16001);
        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("pk1", null, "repo-k", null, null, "ADMIN_ONLY", null, tooLongKnowledge, List.of())
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_KNOWLEDGE_NOTES");

        List<QuickPromptItem> tooManyPrompts = java.util.stream.IntStream.rangeClosed(1, 9)
                .mapToObj(i -> new QuickPromptItem("标题" + i, "问题" + i))
                .toList();
        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("pk2", null, "repo-k", null, null, "ADMIN_ONLY", null, "知识", tooManyPrompts)
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_QUICK_PROMPTS");

        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("pk3", null, "repo-k", null, null, "ADMIN_ONLY", null, null,
                        List.of(new QuickPromptItem("仅标题", "  ")))
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_QUICK_PROMPTS");

        UUID pid = UUID.randomUUID();
        ProjectEntity existing = new ProjectEntity(
                pid, "pk4", null, "ZIP", "pk4.zip", null, true,
                "/tmp/pk4", null, "READY", null, "READY", "ok", null,
                null, null, ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC), null, Map.of()
        );
        when(projectRepository.findActiveById(pid)).thenReturn(Optional.of(existing));

        List<QuickPromptItem> updatedPrompts = List.of(new QuickPromptItem("  PC 转 APP ", "  如何改写  "));
        projectService.updateProject(pid, new UpdateProjectRequest(
                "pk4", null, null, null, null, null, null, null, null, "ALL", null, null,
                "  核心表：t_job_ticket  ", updatedPrompts
        ));

        verify(projectRepository).updateMetadata(
                eq(pid), eq("pk4"), eq(null), eq(null), eq(true), eq(null), eq(null),
                eq(null), eq("ALL"), eq(null), eq(Map.of()),
                eq("核心表：t_job_ticket"),
                eq(List.of(new QuickPromptItem("PC 转 APP", "如何改写"))),
                eq(ProjectEntity.ACCESS_ALL)
        );
    }

    @Test
    void supportsMemberRbacAndWebhookSignatureVerification() throws Exception {
        Path hostRoot = Files.createDirectories(tempDir.resolve("host-rbac"));
        Files.createDirectories(hostRoot.resolve("repo-rbac"));
        properties.setHostProjectsRoot(hostRoot.toString());

        assertThatThrownBy(() -> projectService.createDirProject(
                new CreateDirProjectRequest("p-bad-scope", null, "repo-rbac", null, null, "ADMIN_ONLY",
                        null, null, List.of(), "PUBLIC", List.of())
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_ACCESS_SCOPE");

        UUID userId = UUID.randomUUID();
        AdminProjectDto created = projectService.createDirProject(
                new CreateDirProjectRequest("p-members", null, "repo-rbac", null, null, "ADMIN_ONLY",
                        null, null, List.of(), "members", List.of(userId, userId))
        );
        assertThat(created.accessScope()).isEqualTo(ProjectEntity.ACCESS_MEMBERS);
        assertThat(created.memberUserIds()).containsExactly(userId);
        verify(projectRepository).replaceMembers(created.id(), List.of(userId));

        AuthenticatedUser regular = new AuthenticatedUser(userId, "dev", "USER", "ACTIVE", 1);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), "admin", "ADMIN", "ACTIVE", 1);
        when(projectRepository.findReadyForUser(userId)).thenReturn(List.of());
        when(projectRepository.findReadyForUsers()).thenReturn(List.of());
        projectService.listReadyUserProjects(regular);
        projectService.listReadyUserProjects(admin);
        verify(projectRepository).findReadyForUser(userId);
        verify(projectRepository).findReadyForUsers();

        // Webhook rotation & verification
        UUID gitId = UUID.randomUUID();
        SecretCryptoService crypto = new SecretCryptoService(properties);
        ProjectEntity dirEntity = new ProjectEntity(
                created.id(), "p-members", null, "DIR", "repo-rbac", null, true,
                hostRoot.resolve("repo-rbac").toString(), null, "READY", null, "READY", "ok", null,
                null, null, ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC), null, Map.of()
        );
        when(projectRepository.findActiveById(created.id())).thenReturn(Optional.of(dirEntity));
        assertThatThrownBy(() -> projectService.rotateOrClearWebhookSecret(created.id(), false))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("WEBHOOK_GIT_ONLY");

        ProjectEntity gitNoWebhook = new ProjectEntity(
                gitId, "git-proj", null, "GIT", "https://git.local/a.git", "main", true,
                tempDir.resolve("managed/" + gitId + "/repo").toString(), null, "READY", null, "READY", "ok", null,
                null, null, ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC),
                null, Map.of(), null, List.of(), ProjectEntity.ACCESS_ALL, null
        );
        when(projectRepository.findActiveById(gitId)).thenReturn(Optional.of(gitNoWebhook));
        assertThatThrownBy(() -> projectService.triggerWebhookRefresh(gitId, new byte[0], "any", null, null))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("WEBHOOK_NOT_ENABLED");

        WebhookSecretResponse generated = projectService.rotateOrClearWebhookSecret(gitId, false);
        assertThat(generated.hasWebhookSecret()).isTrue();
        assertThat(generated.secret()).hasSize(64);
        byte[] encSecret = crypto.encrypt(generated.secret());

        ProjectEntity gitWithWebhook = new ProjectEntity(
                gitId, "git-proj", null, "GIT", "https://git.local/a.git", "main", true,
                tempDir.resolve("managed/" + gitId + "/repo").toString(), null, "READY", null, "READY", "ok", null,
                null, null, ProjectEntity.CITATION_ADMIN_ONLY,
                null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC),
                null, Map.of(), null, List.of(), ProjectEntity.ACCESS_ALL, encSecret
        );
        when(projectRepository.findActiveById(gitId)).thenReturn(Optional.of(gitWithWebhook));

        byte[] body = "{\"ref\":\"refs/heads/main\"}".getBytes(StandardCharsets.UTF_8);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(generated.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sigHex = HexFormat.of().formatHex(mac.doFinal(body));

        assertThat(projectService.triggerWebhookRefresh(gitId, body, null, sigHex, null).get("status"))
                .isEqualTo("accepted");
        assertThat(projectService.triggerWebhookRefresh(gitId, body, generated.secret(), null, null).get("status"))
                .isEqualTo("accepted");
        assertThat(projectService.triggerWebhookRefresh(gitId, body, null, null, "sha256=" + sigHex).get("status"))
                .isEqualTo("accepted");
        assertThatThrownBy(() -> projectService.triggerWebhookRefresh(gitId, body, "wrong", null, null))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_WEBHOOK_SIGNATURE");
    }

    private byte[] createZipBytes(String entryName, String content) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
