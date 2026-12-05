package com.consultai.project;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.common.AppException;
import com.consultai.config.AppProperties;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.llm.LlmConfigService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.jgit.lib.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orchestrates directory, Git/Submodule, and Zip project ingestion, refresh, metadata updates, and soft deletion.
 */
@Service
public class ProjectService {

    private static final long MAX_ZIP_UPLOAD_BYTES = 200L * 1024L * 1024L;
    private static final int MAX_SYSTEM_PROMPT_CHARS = 8000;
    private static final int MAX_KNOWLEDGE_NOTES_CHARS = 16_000;
    private static final int MAX_QUICK_PROMPTS = 8;
    private static final int MAX_QUICK_PROMPT_TITLE_CHARS = 40;
    private static final int MAX_QUICK_PROMPT_BODY_CHARS = 2_000;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ProjectRepository projectRepository;
    private final ProjectPathSandbox sandbox;
    private final ZipArchiveExtractor zipExtractor;
    private final ProjectAsyncWorker asyncWorker;
    private final LlmConfigService llmConfigService;
    private final SecretCryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final AppProperties properties;

    public ProjectService(
            ProjectRepository projectRepository,
            ProjectPathSandbox sandbox,
            ZipArchiveExtractor zipExtractor,
            ProjectAsyncWorker asyncWorker,
            LlmConfigService llmConfigService,
            SecretCryptoService cryptoService,
            ObjectMapper objectMapper,
            AppProperties properties
    ) {
        this.projectRepository = projectRepository;
        this.sandbox = sandbox;
        this.zipExtractor = zipExtractor;
        this.asyncWorker = asyncWorker;
        this.llmConfigService = llmConfigService;
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public ProjectCapabilitiesDto getCapabilities() {
        return new ProjectCapabilitiesDto(isHostDirEnabled(), 200, Math.max(1, properties.getAgentMaxIterations()));
    }

    public List<AdminProjectDto> listAdminProjects() {
        Map<UUID, List<UUID>> membersByProject = projectRepository.findAllProjectMembers();
        return projectRepository.findAllActive().stream()
                .map(project -> project.toAdminDto(membersByProject.getOrDefault(project.id(), List.of())))
                .toList();
    }

    public AdminProjectDto getAdminProject(UUID id) {
        ProjectEntity project = requireActiveProject(id);
        return project.toAdminDto(projectRepository.findMemberUserIds(id));
    }

    public List<UserProjectDto> listReadyUserProjects(AuthenticatedUser user) {
        String userRole = user != null && user.role() != null ? user.role() : "USER";
        List<ProjectEntity> projects = (user != null && "ADMIN".equalsIgnoreCase(userRole))
                ? projectRepository.findReadyForUsers()
                : projectRepository.findReadyForUser(user != null ? user.id() : null);
        return projects.stream()
                .map(project -> project.toUserDto(userRole))
                .toList();
    }

    public List<UserProjectDto> listReadyUserProjects(String userRole) {
        return projectRepository.findReadyForUsers().stream()
                .map(project -> project.toUserDto(userRole))
                .toList();
    }

    public AdminProjectDto createDirProject(CreateDirProjectRequest req) {
        if (!isHostDirEnabled()) {
            throw AppException.badRequest(
                    "HOST_DIR_DISABLED",
                    "未配置宿主机工程挂载根目录 HOST_PROJECTS_ROOT，目录类型接入不可用"
            );
        }
        String trimmedName = normalizeName(req.name());
        ensureUniqueActiveName(trimmedName, null);
        validateOptionalModelBinding(req.llmConfigId());
        String systemPrompt = normalizeSystemPrompt(req.systemPrompt());
        String citationVisibility = normalizeCitationVisibility(req.citationVisibility(), ProjectEntity.CITATION_ADMIN_ONLY);
        String knowledgeNotes = normalizeKnowledgeNotes(req.knowledgeNotes());
        List<QuickPromptItem> quickPrompts = normalizeQuickPrompts(req.quickPrompts(), List.of());
        String accessScope = normalizeAccessScope(req.accessScope(), ProjectEntity.ACCESS_ALL);
        List<UUID> memberIds = normalizeMemberIds(req.memberUserIds());

        Path resolvedDir = sandbox.resolveHostSubDirectory(effectiveHostDirRoot(), req.subPath());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UUID id = UUID.randomUUID();
        ProjectEntity entity = new ProjectEntity(
                id,
                trimmedName,
                normalizeOptionalText(req.description()),
                "DIR",
                req.subPath().trim(),
                null,
                true,
                resolvedDir.toString(),
                null,
                "READY",
                null,
                "ANALYZING",
                null,
                null,
                req.llmConfigId(),
                systemPrompt,
                citationVisibility,
                null,
                now,
                now,
                req.agentMaxIterations(),
                Map.of(),
                knowledgeNotes,
                quickPrompts,
                accessScope,
                null
        );
        projectRepository.insert(entity);
        if (!memberIds.isEmpty()) {
            projectRepository.replaceMembers(id, memberIds);
        }
        asyncWorker.runOverviewAsync(id, resolvedDir, null);
        return entity.toAdminDto(memberIds);
    }

    public AdminProjectDto createGitProject(CreateGitProjectRequest req) {
        String trimmedName = normalizeName(req.name());
        ensureUniqueActiveName(trimmedName, null);
        validateOptionalModelBinding(req.llmConfigId());
        GitUrlValidator.validateHttpGitUrl(req.gitUrl());
        String systemPrompt = normalizeSystemPrompt(req.systemPrompt());
        String citationVisibility = normalizeCitationVisibility(req.citationVisibility(), ProjectEntity.CITATION_ADMIN_ONLY);
        String knowledgeNotes = normalizeKnowledgeNotes(req.knowledgeNotes());
        List<QuickPromptItem> quickPrompts = normalizeQuickPrompts(req.quickPrompts(), List.of());
        String accessScope = normalizeAccessScope(req.accessScope(), ProjectEntity.ACCESS_ALL);
        List<UUID> memberIds = normalizeMemberIds(req.memberUserIds());

        Map<String, String> branches = normalizeSubmoduleBranches(req.submoduleBranches());
        boolean initSubmodules = req.initSubmodules() == null || req.initSubmodules();
        GitCredential credential = buildCredential(req.gitUsername(), req.gitToken());
        byte[] credEnc = encryptCredential(credential);

        UUID id = UUID.randomUUID();
        Path projectDir = managedProjectRoot(id);
        Path repoDir = projectDir.resolve("repo");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        ProjectEntity entity = new ProjectEntity(
                id,
                trimmedName,
                normalizeOptionalText(req.description()),
                "GIT",
                req.gitUrl().trim(),
                normalizeOptionalText(req.gitBranch()),
                initSubmodules,
                repoDir.toString(),
                credEnc,
                "PREPARING",
                null,
                "PENDING",
                null,
                null,
                req.llmConfigId(),
                systemPrompt,
                citationVisibility,
                null,
                now,
                now,
                req.agentMaxIterations(),
                branches,
                knowledgeNotes,
                quickPrompts,
                accessScope,
                null
        );
        projectRepository.insert(entity);
        if (!memberIds.isEmpty()) {
            projectRepository.replaceMembers(id, memberIds);
        }
        asyncWorker.runGitCloneAsync(
                id,
                entity.sourceRef(),
                entity.gitBranch(),
                initSubmodules,
                credential,
                projectDir,
                repoDir,
                branches
        );
        return entity.toAdminDto(memberIds);
    }

    public AdminProjectDto createZipProject(
            String name,
            String description,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            Integer agentMaxIterations,
            MultipartFile file
    ) {
        return createZipProject(name, description, llmConfigId, systemPrompt, citationVisibility,
                agentMaxIterations, null, file);
    }

    public AdminProjectDto createZipProject(
            String name,
            String description,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            Integer agentMaxIterations,
            String knowledgeNotes,
            MultipartFile file
    ) {
        String trimmedName = normalizeName(name);
        ensureUniqueActiveName(trimmedName, null);
        validateOptionalModelBinding(llmConfigId);
        String normalizedPrompt = normalizeSystemPrompt(systemPrompt);
        String normalizedVisibility = normalizeCitationVisibility(citationVisibility, ProjectEntity.CITATION_ADMIN_ONLY);
        String normalizedKnowledge = normalizeKnowledgeNotes(knowledgeNotes);
        if (agentMaxIterations != null && agentMaxIterations < 1) {
            throw AppException.badRequest("INVALID_ITERATION_LIMIT", "检索轮数必须为正整数");
        }
        String originalFilename = validateZipMultipart(file);

        UUID id = UUID.randomUUID();
        Path projectDir = managedProjectRoot(id);
        Path targetDir = projectDir.resolve("v" + System.currentTimeMillis() + "-" + System.nanoTime());
        extractMultipartZip(file, targetDir);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ProjectEntity entity = new ProjectEntity(
                id,
                trimmedName,
                normalizeOptionalText(description),
                "ZIP",
                originalFilename,
                null,
                true,
                targetDir.toString(),
                null,
                "READY",
                null,
                "ANALYZING",
                null,
                null,
                llmConfigId,
                normalizedPrompt,
                normalizedVisibility,
                null,
                now,
                now,
                agentMaxIterations,
                Map.of(),
                normalizedKnowledge,
                List.of()
        );
        projectRepository.insert(entity);
        asyncWorker.runOverviewAsync(id, targetDir, null);
        return entity.toAdminDto();
    }

    public AdminProjectDto updateProject(UUID id, UpdateProjectRequest req) {
        ProjectEntity existing = requireActiveProject(id);
        String trimmedName = normalizeName(req.name());
        ensureUniqueActiveName(trimmedName, id);
        validateOptionalModelBinding(req.llmConfigId());
        String nextPrompt = normalizeSystemPrompt(req.systemPrompt());
        String nextVisibility = normalizeCitationVisibility(req.citationVisibility(), existing.citationVisibility());
        String nextKnowledge = normalizeKnowledgeNotes(req.knowledgeNotes());
        List<QuickPromptItem> nextQuickPrompts = normalizeQuickPrompts(req.quickPrompts(), existing.quickPrompts());
        String nextAccessScope = normalizeAccessScope(req.accessScope(), existing.accessScope());

        Map<String, String> nextSubmoduleBranches = req.submoduleBranches() == null
                ? existing.submoduleBranches() : normalizeSubmoduleBranches(req.submoduleBranches());
        if (!"GIT".equals(existing.sourceType()) && !nextSubmoduleBranches.isEmpty()) {
            throw AppException.badRequest("INVALID_SUBMODULE_BRANCH", "只有 Git 工程可以配置子模块分支");
        }
        String nextBranch = existing.gitBranch();
        boolean nextInitSubmodules = existing.initSubmodules();
        byte[] nextCredEnc = existing.gitCredentialEnc();

        if ("GIT".equals(existing.sourceType())) {
            nextBranch = normalizeOptionalText(req.gitBranch());
            if (req.initSubmodules() != null) {
                nextInitSubmodules = req.initSubmodules();
            }
            if (Boolean.TRUE.equals(req.clearGitCredential())) {
                nextCredEnc = null;
            } else {
                GitCredential updatedCred = buildCredential(req.gitUsername(), req.gitToken());
                if (updatedCred != null) {
                    nextCredEnc = encryptCredential(updatedCred);
                }
            }
        }

        projectRepository.updateMetadata(
                id,
                trimmedName,
                normalizeOptionalText(req.description()),
                nextBranch,
                nextInitSubmodules,
                nextCredEnc,
                req.llmConfigId(),
                nextPrompt,
                nextVisibility,
                req.agentMaxIterations(),
                nextSubmoduleBranches,
                nextKnowledge,
                nextQuickPrompts,
                nextAccessScope
        );
        if (req.memberUserIds() != null) {
            projectRepository.replaceMembers(id, normalizeMemberIds(req.memberUserIds()));
        }
        return getAdminProject(id);
    }

    public AdminProjectDto refreshProject(UUID id) {
        ProjectEntity existing = requireActiveProject(id);
        if ("PREPARING".equals(existing.status())) {
            throw AppException.conflict("PROJECT_BUSY", "工程正在准备中，请稍后再刷新");
        }

        return switch (existing.sourceType()) {
            case "DIR" -> {
                if (!isHostDirEnabled()) {
                    throw AppException.badRequest("HOST_DIR_DISABLED", "未配置宿主机工程挂载根目录，无法刷新目录工程");
                }
                Path resolved = sandbox.resolveHostSubDirectory(effectiveHostDirRoot(), existing.sourceRef());
                projectRepository.updateStatusAndOverviewStatus(id, "READY", null, "ANALYZING");
                asyncWorker.runOverviewAsync(id, resolved, null);
                yield requireActiveProject(id).toAdminDto();
            }
            case "GIT" -> {
                GitCredential credential = decryptCredential(existing.gitCredentialEnc());
                Path projectDir = managedProjectRoot(id);
                Path repoDir = existing.rootPath() != null && !existing.rootPath().isBlank()
                        ? Path.of(existing.rootPath())
                        : projectDir.resolve("repo");
                projectRepository.updateStatus(id, "PREPARING", null);
                asyncWorker.runGitPullAsync(
                        id,
                        existing.sourceRef(),
                        existing.gitBranch(),
                        existing.initSubmodules(),
                        credential,
                        projectDir,
                        repoDir,
                        existing.submoduleBranches()
                );
                yield requireActiveProject(id).toAdminDto();
            }
            case "ZIP" -> throw AppException.badRequest(
                    "ZIP_REFRESH_REQUIRES_UPLOAD",
                    "Zip 工程刷新请重新上传新的压缩包"
            );
            default -> throw AppException.badRequest("UNSUPPORTED_SOURCE_TYPE", "不支持的工程类型");
        };
    }

    public AdminProjectDto refreshZipProject(UUID id, MultipartFile file) {
        ProjectEntity existing = requireActiveProject(id);
        if (!"ZIP".equals(existing.sourceType())) {
            throw AppException.badRequest("NOT_ZIP_PROJECT", "仅 Zip 类型工程支持上传包刷新");
        }
        if ("PREPARING".equals(existing.status())) {
            throw AppException.conflict("PROJECT_BUSY", "工程正在处理中，请稍后再试");
        }

        String originalFilename = validateZipMultipart(file);
        Path projectDir = managedProjectRoot(id);
        Path newVersionDir = projectDir.resolve("v" + System.currentTimeMillis() + "-" + System.nanoTime());
        extractMultipartZip(file, newVersionDir);

        String oldRootPath = existing.rootPath();
        projectRepository.updateRootPathAndReady(
                id,
                newVersionDir.toString(),
                originalFilename,
                "READY",
                null,
                "ANALYZING"
        );

        if (oldRootPath != null && !oldRootPath.isBlank()) {
            Path oldPath = Path.of(oldRootPath);
            if (!oldPath.equals(newVersionDir)) {
                try {
                    sandbox.deleteDirectorySafely(projectDir, oldPath);
                } catch (Exception ignored) {
                }
            }
        }

        asyncWorker.runOverviewAsync(id, newVersionDir, null);
        return requireActiveProject(id).toAdminDto();
    }

    public WebhookSecretResponse rotateOrClearWebhookSecret(UUID id, boolean clear) {
        ProjectEntity existing = requireActiveProject(id);
        if (!"GIT".equals(existing.sourceType())) {
            throw AppException.badRequest("WEBHOOK_GIT_ONLY", "仅 Git 类型工程支持配置 Webhook 自动同步");
        }
        String webhookPath = "/api/webhooks/projects/" + id + "/refresh";
        if (clear) {
            projectRepository.updateWebhookSecret(id, null);
            return new WebhookSecretResponse(id, false, null, webhookPath);
        }
        byte[] randomBytes = new byte[32];
        SECURE_RANDOM.nextBytes(randomBytes);
        String plainSecret = HexFormat.of().formatHex(randomBytes);
        byte[] encrypted = cryptoService.encrypt(plainSecret);
        projectRepository.updateWebhookSecret(id, encrypted);
        return new WebhookSecretResponse(id, true, plainSecret, webhookPath);
    }

    public Map<String, String> triggerWebhookRefresh(
            UUID id,
            byte[] rawBody,
            String tokenHeader,
            String gogsSignature,
            String hubSignature256
    ) {
        ProjectEntity existing = requireActiveProject(id);
        if (!"GIT".equals(existing.sourceType())
                || existing.webhookSecretEnc() == null
                || existing.webhookSecretEnc().length == 0) {
            throw AppException.forbidden("WEBHOOK_NOT_ENABLED", "该工程未启用 Webhook 自动同步");
        }
        String secret = cryptoService.decrypt(existing.webhookSecretEnc());
        if (!verifyWebhookAuth(secret, rawBody, tokenHeader, gogsSignature, hubSignature256)) {
            throw AppException.unauthorized("INVALID_WEBHOOK_SIGNATURE", "Webhook 签名或令牌校验失败");
        }
        if ("PREPARING".equals(existing.status())) {
            return Map.of("status", "already_preparing", "projectId", id.toString());
        }
        refreshProject(id);
        return Map.of("status", "accepted", "projectId", id.toString());
    }

    public void softDelete(UUID id) {
        ProjectEntity existing = requireActiveProject(id);
        projectRepository.softDelete(id);
        if ("GIT".equals(existing.sourceType()) || "ZIP".equals(existing.sourceType())) {
            sandbox.deleteDirectorySafely(managedBaseDir(), managedProjectRoot(id));
        }
    }

    public ProjectEntity requireActiveProject(UUID id) {
        return projectRepository.findActiveById(id)
                .orElseThrow(() -> AppException.notFound("PROJECT_NOT_FOUND", "工程不存在"));
    }

    public boolean isHostDirEnabled() {
        String configuredRoot = properties.getHostProjectsRoot();
        return configuredRoot != null && !configuredRoot.isBlank();
    }

    private Path effectiveHostDirRoot() {
        String mountDir = properties.getHostProjectsMountDir();
        if (mountDir != null && !mountDir.isBlank()) {
            return Path.of(mountDir.trim());
        }
        return Path.of(properties.getHostProjectsRoot().trim());
    }

    private Path managedBaseDir() {
        return Path.of(properties.getManagedDataDir()).toAbsolutePath().normalize();
    }

    private Path managedProjectRoot(UUID projectId) {
        return managedBaseDir().resolve(projectId.toString());
    }

    private String normalizeName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw AppException.badRequest("INVALID_PROJECT_NAME", "工程名称不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 128) {
            throw AppException.badRequest("INVALID_PROJECT_NAME", "工程名称不能超过 128 个字符");
        }
        return trimmed;
    }

    private String normalizeOptionalText(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private Map<String, String> normalizeSubmoduleBranches(Map<String, String> requested) {
        if (requested == null || requested.isEmpty()) {
            return Map.of();
        }
        Map<String, String> branches = new HashMap<>();
        for (var entry : requested.entrySet()) {
            String path = entry.getKey() == null ? "" : entry.getKey().strip();
            String branch = entry.getValue() == null ? "" : entry.getValue().strip();
            if (path.contains("\\") || path.matches("^[A-Za-z]:.*") || path.chars().anyMatch(Character::isISOControl)) {
                throw AppException.badRequest("INVALID_SUBMODULE_BRANCH", "请填写相对工程根目录的子模块路径");
            }
            for (String segment : path.split("/", -1)) {
                if (segment.isEmpty() || segment.equals(".") || segment.equals("..") || segment.equalsIgnoreCase(".git")) {
                    throw AppException.badRequest("INVALID_SUBMODULE_BRANCH", "子模块路径包含无效的目录名：" + path);
                }
            }
            if (branch.isEmpty() || branch.startsWith("-") || branch.startsWith("refs/") || branch.equals("HEAD")
                    || !Repository.isValidRefName("refs/heads/" + branch)) {
                throw AppException.badRequest("INVALID_SUBMODULE_BRANCH", "子模块 " + path + " 的分支名无效，请填写分支短名");
            }
            if (branches.putIfAbsent(path, branch) != null) {
                throw AppException.badRequest("INVALID_SUBMODULE_BRANCH", "子模块路径重复：" + path);
            }
        }
        return Map.copyOf(branches);
    }

    private String normalizeSystemPrompt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_SYSTEM_PROMPT_CHARS) {
            throw AppException.badRequest(
                    "INVALID_SYSTEM_PROMPT",
                    "工程全局 Prompt 不能超过 " + MAX_SYSTEM_PROMPT_CHARS + " 个字符"
            );
        }
        return trimmed;
    }

    private String normalizeKnowledgeNotes(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_KNOWLEDGE_NOTES_CHARS) {
            throw AppException.badRequest(
                    "INVALID_KNOWLEDGE_NOTES",
                    "工程补充知识不能超过 " + MAX_KNOWLEDGE_NOTES_CHARS + " 个字符"
            );
        }
        return trimmed;
    }

    private List<QuickPromptItem> normalizeQuickPrompts(List<QuickPromptItem> raw, List<QuickPromptItem> fallback) {
        if (raw == null) {
            return fallback != null ? fallback : List.of();
        }
        if (raw.size() > MAX_QUICK_PROMPTS) {
            throw AppException.badRequest(
                    "INVALID_QUICK_PROMPTS",
                    "快捷提问模板最多配置 " + MAX_QUICK_PROMPTS + " 条"
            );
        }
        List<QuickPromptItem> clean = new java.util.ArrayList<>(raw.size());
        for (QuickPromptItem item : raw) {
            if (item == null) {
                throw AppException.badRequest("INVALID_QUICK_PROMPTS", "快捷提问项不能为空");
            }
            String title = item.title() == null ? "" : item.title().trim();
            String prompt = item.prompt() == null ? "" : item.prompt().trim();
            if (title.isEmpty() || title.length() > MAX_QUICK_PROMPT_TITLE_CHARS) {
                throw AppException.badRequest(
                        "INVALID_QUICK_PROMPTS",
                        "快捷提问标题不能为空且不能超过 " + MAX_QUICK_PROMPT_TITLE_CHARS + " 个字符"
                );
            }
            if (prompt.isEmpty() || prompt.length() > MAX_QUICK_PROMPT_BODY_CHARS) {
                throw AppException.badRequest(
                        "INVALID_QUICK_PROMPTS",
                        "快捷提问内容不能为空且不能超过 " + MAX_QUICK_PROMPT_BODY_CHARS + " 个字符"
                );
            }
            clean.add(new QuickPromptItem(title, prompt));
        }
        return List.copyOf(clean);
    }

    private String normalizeCitationVisibility(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback != null && !fallback.isBlank() ? fallback : ProjectEntity.CITATION_ADMIN_ONLY;
        }
        String normalized = raw.trim().toUpperCase();
        if (ProjectEntity.CITATION_ADMIN_ONLY.equals(normalized) || ProjectEntity.CITATION_ALL.equals(normalized)) {
            return normalized;
        }
        throw AppException.badRequest("INVALID_CITATION_VISIBILITY", "代码位置可见性仅支持 ADMIN_ONLY 或 ALL");
    }

    private String normalizeAccessScope(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback != null && !fallback.isBlank() ? fallback : ProjectEntity.ACCESS_ALL;
        }
        String normalized = raw.trim().toUpperCase();
        if (ProjectEntity.ACCESS_ALL.equals(normalized) || ProjectEntity.ACCESS_MEMBERS.equals(normalized)) {
            return normalized;
        }
        throw AppException.badRequest("INVALID_ACCESS_SCOPE", "工程可见范围仅支持 ALL 或 MEMBERS");
    }

    private List<UUID> normalizeMemberIds(List<UUID> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<UUID> unique = new LinkedHashSet<>();
        for (UUID id : raw) {
            if (id != null) {
                unique.add(id);
            }
        }
        return List.copyOf(unique);
    }

    private boolean verifyWebhookAuth(
            String secret,
            byte[] rawBody,
            String tokenHeader,
            String gogsSignature,
            String hubSignature256
    ) {
        if (secret == null || secret.isEmpty()) {
            return false;
        }
        if (tokenHeader != null && !tokenHeader.isBlank() && constantTimeEquals(secret, tokenHeader.trim())) {
            return true;
        }
        byte[] payload = rawBody != null ? rawBody : new byte[0];
        String expectedHex = hmacSha256Hex(secret, payload);
        if (gogsSignature != null && !gogsSignature.isBlank()) {
            String candidate = gogsSignature.trim();
            if (candidate.startsWith("sha256=")) {
                candidate = candidate.substring("sha256=".length());
            }
            if (constantTimeEquals(expectedHex, candidate.toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        if (hubSignature256 != null && !hubSignature256.isBlank()) {
            if (constantTimeEquals("sha256=" + expectedHex, hubSignature256.trim().toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String hmacSha256Hex(String secret, byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (Exception ex) {
            throw new IllegalStateException("计算 Webhook HMAC 签名失败", ex);
        }
    }

    private void ensureUniqueActiveName(String name, UUID excludeId) {
        if (projectRepository.existsActiveByName(name, excludeId)) {
            throw AppException.conflict("PROJECT_NAME_EXISTS", "已存在同名工程：" + name);
        }
    }

    private void validateOptionalModelBinding(UUID llmConfigId) {
        if (llmConfigId != null) {
            llmConfigService.requireEntity(llmConfigId);
        }
    }

    private GitCredential buildCredential(String username, String token) {
        GitCredential cred = new GitCredential(username, token);
        return cred.hasCredentials() ? cred : null;
    }

    private byte[] encryptCredential(GitCredential credential) {
        if (credential == null) {
            return null;
        }
        try {
            String json = objectMapper.writeValueAsString(credential);
            return cryptoService.encrypt(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("序列化 Git 凭证失败", ex);
        }
    }

    private GitCredential decryptCredential(byte[] enc) {
        if (enc == null || enc.length == 0) {
            return null;
        }
        try {
            String json = cryptoService.decrypt(enc);
            return objectMapper.readValue(json, GitCredential.class);
        } catch (IOException ex) {
            throw new IllegalStateException("读取加密的 Git 凭证失败", ex);
        }
    }

    private String validateZipMultipart(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw AppException.badRequest("EMPTY_FILE", "请上传非空的 Zip 压缩包");
        }
        if (file.getSize() > MAX_ZIP_UPLOAD_BYTES) {
            throw new AppException(
                    org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,
                    "FILE_TOO_LARGE",
                    "上传文件超过大小限制（最大 200MB）"
            );
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.toLowerCase().endsWith(".zip")) {
            throw AppException.badRequest("INVALID_FILE_TYPE", "仅支持上传 .zip 格式压缩包");
        }
        return originalFilename;
    }

    private void extractMultipartZip(MultipartFile file, Path targetDir) {
        Path tempZip = null;
        try {
            tempZip = Files.createTempFile("consult-upload-", ".zip");
            file.transferTo(tempZip);
            zipExtractor.extractSafely(tempZip, targetDir);
        } catch (AppException ex) {
            throw ex;
        } catch (IOException ex) {
            throw AppException.badRequest("ZIP_UPLOAD_FAILED", "保存上传文件失败: " + ex.getMessage());
        } finally {
            if (tempZip != null) {
                try {
                    Files.deleteIfExists(tempZip);
                } catch (IOException ignored) {
                }
            }
        }
    }
}
