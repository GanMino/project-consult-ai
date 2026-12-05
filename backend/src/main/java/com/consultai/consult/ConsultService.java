package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.auth.SysUser;
import com.consultai.auth.UserRepository;
import com.consultai.common.AppException;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.crypto.SecretSanitizer;
import com.consultai.llm.ChatModelFactory;
import com.consultai.llm.LlmConfigEntity;
import com.consultai.llm.LlmConfigService;
import com.consultai.project.ProjectEntity;
import com.consultai.project.ProjectRepository;
import dev.langchain4j.model.chat.StreamingChatModel;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates conversation CRUD, read-only project file preview, concurrency locks,
 * SSE streaming Q&A, heartbeats, and cancellation.
 */
@Service
public class ConsultService {

    private static final long SSE_TIMEOUT_MS = 600_000L;
    private static final long HEARTBEAT_INTERVAL_SECONDS = 15L;
    private static final Duration LLM_HTTP_TIMEOUT = Duration.ofSeconds(120);
    private static final String DEFAULT_TITLE = "新会话";
    private static final int AUTO_TITLE_MAX_LEN = 30;

    static final class ActiveStream {
        final SseEmitter emitter;
        final UUID answerId;
        final StringBuilder draft = new StringBuilder();
        final Map<Integer, ToolTraceItem> trace = new java.util.LinkedHashMap<>();
        List<UUID> related = List.of();
        int round;
        int limit;
        volatile boolean detached;
        volatile boolean ready;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Object sendLock = new Object();

        ActiveStream(SseEmitter emitter, UUID answerId) {
            this.answerId = answerId;
            this.emitter = emitter;
        }
    }

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final ProjectRepository projectRepository;
    private final LlmConfigService llmConfigService;
    private final SecretCryptoService cryptoService;
    private final ChatModelFactory chatModelFactory;
    private final ConsultAgentEngine agentEngine;
    private final CodeToolExecutor toolExecutor;
    private final Executor consultStreamExecutor;
    private final UserRepository userRepository;

    private final ConcurrentHashMap<UUID, ActiveStream> activeStreams = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sse-heartbeat");
        t.setDaemon(true);
        return t;
    });

    public ConsultService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            ProjectRepository projectRepository,
            LlmConfigService llmConfigService,
            SecretCryptoService cryptoService,
            ChatModelFactory chatModelFactory,
            ConsultAgentEngine agentEngine,
            CodeToolExecutor toolExecutor,
            @Qualifier("consultStreamExecutor") Executor consultStreamExecutor
    ) {
        this(conversationRepository, messageRepository, projectRepository, llmConfigService,
                cryptoService, chatModelFactory, agentEngine, toolExecutor, consultStreamExecutor, null);
    }

    @Autowired
    public ConsultService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            ProjectRepository projectRepository,
            LlmConfigService llmConfigService,
            SecretCryptoService cryptoService,
            ChatModelFactory chatModelFactory,
            ConsultAgentEngine agentEngine,
            CodeToolExecutor toolExecutor,
            @Qualifier("consultStreamExecutor") Executor consultStreamExecutor,
            UserRepository userRepository
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.projectRepository = projectRepository;
        this.llmConfigService = llmConfigService;
        this.cryptoService = cryptoService;
        this.chatModelFactory = chatModelFactory;
        this.agentEngine = agentEngine;
        this.toolExecutor = toolExecutor;
        this.consultStreamExecutor = consultStreamExecutor;
        this.userRepository = userRepository;
    }

    @PreDestroy
    public void shutdownScheduler() {
        heartbeatScheduler.shutdownNow();
    }

    public List<ConversationDto> listConversations(AuthenticatedUser user, UUID projectId) {
        String role = roleOf(user);
        return conversationRepository.findByUser(user.id(), projectId).stream()
                .map(entity -> entity.toDto(role))
                .toList();
    }

    public ConversationDto createConversation(AuthenticatedUser user, CreateConversationRequest request) {
        ProjectEntity project = requireReadyActiveProject(request.projectId());
        requireProjectAccess(project, user);
        String title = (request.title() != null && !request.title().isBlank())
                ? request.title().trim()
                : DEFAULT_TITLE;
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        conversationRepository.insert(id, user.id(), project.id(), title, now);
        boolean canViewCode = project.allowsCodeLocationsFor(roleOf(user));
        return new ConversationDto(id, project.id(), project.name(), false, canViewCode, title, now);
    }

    public void deleteConversation(UUID userId, UUID conversationId) {
        requireOwnedConversation(userId, conversationId);
        cancelStreamInternal(conversationId);
        conversationRepository.deleteByIdAndUser(conversationId, userId);
    }

    public ConversationDto renameConversation(AuthenticatedUser user, UUID conversationId, String rawTitle) {
        ConversationEntity existing = requireOwnedConversation(user.id(), conversationId);
        if (rawTitle == null || rawTitle.isBlank()) {
            throw AppException.badRequest("INVALID_TITLE", "会话标题不能为空");
        }
        String trimmed = rawTitle.trim();
        if (trimmed.length() > 128) {
            throw AppException.badRequest("INVALID_TITLE", "会话标题不能超过 128 个字符");
        }
        conversationRepository.updateTitle(conversationId, trimmed);
        return new ConversationDto(
                existing.id(),
                existing.projectId(),
                existing.projectName(),
                existing.projectDeleted(),
                ProjectEntity.allowsCodeLocations(existing.projectCitationVisibility(), roleOf(user)),
                trimmed,
                existing.createdAt(),
                existing.relatedProjectIds()
        );
    }

    public List<MessageDto> listMessages(AuthenticatedUser user, UUID conversationId) {
        ConversationEntity conv = requireOwnedConversation(user.id(), conversationId);
        boolean canViewCode = ProjectEntity.allowsCodeLocations(conv.projectCitationVisibility(), roleOf(user));
        var visibility = new java.util.HashMap<UUID, Boolean>();
        return messageRepository.findByConversationId(conversationId).stream()
                .map(msg -> {
                    MessageDto dto = msg.toDto();
                    if (canViewCode && dto.relatedProjectIds().stream().allMatch(id -> visibility.computeIfAbsent(id,
                            key -> linkedCodeVisible(key, roleOf(user))))) {
                        return dto;
                    }
                    return new MessageDto(
                            dto.id(),
                            dto.conversationId(),
                            dto.role(),
                            dto.content(),
                            sanitizeToolTrace(dto.toolTrace()),
                            List.of(),
                            dto.finishReason(), dto.sourceRevision(), dto.createdAt(), dto.attachments(), dto.relatedProjectIds()
                    );
                })
                .toList();
    }

    public ChatAttachment attachment(AuthenticatedUser user, UUID conversationId, UUID messageId, UUID attachmentId) {
        requireOwnedConversation(user.id(), conversationId);
        return messageRepository.attachment(conversationId, messageId, attachmentId);
    }

    public Map<String, Object> projectCapabilities(UUID projectId) {
        var config = llmConfigService.resolveActiveConfigForProject(requireReadyActiveProject(projectId).llmConfigId());
        return Map.of("status", config.visionStatus(), "reasoningLevels", ChatModelFactory.reasoningLevels(config));
    }

    public Map<String, Object> projectCapabilities(AuthenticatedUser user, UUID projectId) {
        ProjectEntity project = requireReadyActiveProject(projectId);
        requireProjectAccess(project, user);
        var config = llmConfigService.resolveActiveConfigForProject(project.llmConfigId());
        return Map.of("status", config.visionStatus(), "reasoningLevels", ChatModelFactory.reasoningLevels(config));
    }

    public ProjectFileViewDto readProjectFile(
            AuthenticatedUser user,
            UUID projectId,
            String path,
            Integer startLine,
            Integer endLine
    ) {
        ProjectEntity project = requireReadyActiveProject(projectId);
        requireProjectAccess(project, user);
        if (!project.allowsCodeLocationsFor(roleOf(user))) {
            throw AppException.forbidden("CODE_LOCATION_FORBIDDEN", "当前工程仅允许管理员查看代码位置");
        }
        if (project.rootPath() == null || project.rootPath().isBlank()) {
            throw AppException.badRequest("PROJECT_ROOT_UNAVAILABLE", "工程根目录不可用");
        }
        return toolExecutor.readFile(Path.of(project.rootPath()), path, startLine, endLine);
    }

    public SseEmitter askStream(
            AuthenticatedUser user,
            UUID conversationId,
            String rawQuestion,
            boolean deepThinking,
            List<ChatAttachment> attachments,
            HttpServletResponse response
    ) {
        return start(user, conversationId, rawQuestion, deepThinking, attachments, null, null, null, 0, response);
    }

    public SseEmitter askStream(AuthenticatedUser user, UUID conversationId, String rawQuestion, boolean deepThinking,
            List<ChatAttachment> attachments, List<UUID> related, String effort, HttpServletResponse response) {
        return start(user, conversationId, rawQuestion, deepThinking, attachments, related, effort, null, 0, response);
    }

    public SseEmitter continueAnswer(AuthenticatedUser user, UUID conversationId, UUID messageId,
            int offset, String effort, HttpServletResponse response) {
        return start(user, conversationId, "续写", false, List.of(), null, effort, messageId, offset, response);
    }

    public record RunSnapshot(boolean active, UUID messageId, String content, List<ToolTraceItem> toolTrace,
                              int round, int limit) {}

    public RunSnapshot currentRun(AuthenticatedUser user, UUID conversationId) {
        ConversationEntity conv = requireOwnedConversation(user.id(), conversationId);
        ActiveStream stream = activeStreams.get(conversationId);
        if (stream == null || !stream.ready) return new RunSnapshot(false, null, "", List.of(), 0, 0);
        boolean canView = ProjectEntity.allowsCodeLocations(conv.projectCitationVisibility(), roleOf(user));
        synchronized (stream.sendLock) {
            List<ToolTraceItem> tools = List.copyOf(stream.trace.values());
            return new RunSnapshot(true, stream.answerId, stream.draft.toString(),
                    canView && stream.related.stream().allMatch(id -> linkedCodeVisible(id, roleOf(user))) ? tools : sanitizeToolTrace(tools), stream.round, stream.limit);
        }
    }

    private SseEmitter start(AuthenticatedUser user, UUID conversationId, String rawQuestion, boolean deepThinking,
            List<ChatAttachment> attachments, List<UUID> requested, String effort, UUID resumeId, int offset, HttpServletResponse response) {
        UUID userId = user.id();
        String userRole = roleOf(user);
        ConversationEntity conversation = requireOwnedConversation(userId, conversationId);
        ProjectEntity project = requireReadyActiveProject(conversation.projectId());
        List<UUID> related = requested == null ? conversation.relatedProjectIds() : new java.util.ArrayList<>(requested);
        if (related.size() > 2 || related.stream().anyMatch(java.util.Objects::isNull) || related.contains(project.id()) || new java.util.HashSet<>(related).size() != related.size())
            throw AppException.badRequest("INVALID_PROJECT_SCOPE", "最多关联两个不同的工程，主工程已自动包含");
        List<ProjectEntity> scope = new java.util.ArrayList<>();
        scope.add(project);
        for (UUID id : related) scope.add(requireReadyActiveProject(id));
        for (ProjectEntity member : scope) {
            requireProjectAccess(member, user);
        }
        if (!related.isEmpty()) {
            for (ProjectEntity member : scope) {
                if (member.rootPath() == null || !java.nio.file.Files.isDirectory(Path.of(member.rootPath())))
                    throw AppException.badRequest("PROJECT_ROOT_UNAVAILABLE", member.name() + "：源码目录不可用");
            }
        }
        boolean canViewCode = scope.stream().allMatch(member -> member.allowsCodeLocationsFor(userRole));

        if (rawQuestion == null || rawQuestion.isBlank()) {
            throw AppException.badRequest("EMPTY_QUESTION", "提问内容不能为空");
        }
        if (resumeId == null && userRepository != null) {
            Integer dailyLimit = userRepository.findById(userId).map(SysUser::dailyAskLimit).orElse(null);
            if (dailyLimit != null && dailyLimit > 0 && messageRepository.countTodayUserQuestions(userId) >= dailyLimit) {
                throw new AppException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "DAILY_QUOTA_EXCEEDED",
                        "今日提问次数已达上限（" + dailyLimit + " 次），请明天再试或联系管理员调整配额"
                );
            }
        }
        String question = rawQuestion.trim();
        var input = attachments == null || attachments.isEmpty() ? null : ChatAttachment.message(question, attachments);

        LlmConfigEntity config = llmConfigService.resolveActiveConfigForProject(project.llmConfigId());
        if (effort != null && !ChatModelFactory.reasoningLevels(config).contains(effort)) {
            throw AppException.badRequest("UNSUPPORTED_REASONING_EFFORT", "当前工程模型不支持所选推理强度，请刷新后重试");
        }
        if ("FAILED".equals(config.visionStatus()) && attachments != null && attachments.stream()
                .anyMatch(f -> f.info().mediaType().startsWith("image/"))) {
            throw AppException.badRequest("MODEL_VISION_FAILED", "当前模型未通过识图测试，请移除图片或更换模型");
        }
        String plainApiKey = cryptoService.decrypt(config.apiKeyEnc());

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        ActiveStream activeStream = new ActiveStream(emitter, resumeId != null ? resumeId : UUID.randomUUID());
        activeStream.related = List.copyOf(related);
        if (activeStreams.putIfAbsent(conversationId, activeStream) != null) {
            throw AppException.conflict("CONVERSATION_BUSY", "当前会话正在生成回答，请等待完成或点击停止生成");
        }

        List<MessageEntity> historyBeforeTurn;
        try {
            historyBeforeTurn = messageRepository.findByConversationId(conversationId);
            if (resumeId == null) {
                UUID messageId = UUID.randomUUID();
                if (!related.equals(conversation.relatedProjectIds())) {
                    messageRepository.insertScopedQuestion(messageId, conversationId, question, attachments, related);
                } else if (input == null) {
                    messageRepository.insert(messageId, conversationId, "user", question, null, null, OffsetDateTime.now(ZoneOffset.UTC));
                } else {
                    messageRepository.insertWithAttachments(messageId, conversationId, question, attachments);
                }
                if (DEFAULT_TITLE.equals(conversation.title())) conversationRepository.updateTitle(conversationId, deriveAutoTitle(question));
            } else {
                MessageEntity last = historyBeforeTurn.isEmpty() ? null : historyBeforeTurn.getLast();
                if (last == null || !last.id().equals(resumeId) || !"LENGTH".equals(last.finishReason()) || last.content().length() != offset) {
                    throw AppException.conflict("ANSWER_CHANGED", "回答状态已变化，请刷新后重试");
                }
                activeStream.draft.append(last.content());
                if (last.toolTrace() != null) last.toolTrace().forEach(t -> activeStream.trace.put(t.step(), t));
            }
            activeStream.ready = true;
        } catch (RuntimeException ex) {
            activeStreams.remove(conversationId, activeStream);
            throw ex;
        }

        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
            response.setHeader("Cache-Control", "no-cache, no-transform");
        }

        Runnable cleanup = () -> activeStream.detached = true;
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(err -> cleanup.run());

        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                () -> sendHeartbeatQuietly(activeStream),
                HEARTBEAT_INTERVAL_SECONDS,
                HEARTBEAT_INTERVAL_SECONDS,
                TimeUnit.SECONDS
        );

        try {
            consultStreamExecutor.execute(() -> runAgentStream(
                    userId, canViewCode, conversationId, project, scope, config, plainApiKey, historyBeforeTurn,
                    question, deepThinking, effort, input, activeStream, heartbeat, resumeId != null
            ));
        } catch (RuntimeException ex) {
            heartbeat.cancel(false);
            activeStreams.remove(conversationId, activeStream);
            throw ex;
        }

        return emitter;
    }

    public boolean cancelStream(UUID userId, UUID conversationId) {
        requireOwnedConversation(userId, conversationId);
        return cancelStreamInternal(conversationId);
    }

    boolean cancelStreamInternal(UUID conversationId) {
        ActiveStream existing = activeStreams.get(conversationId);
        return existing != null && existing.cancelled.compareAndSet(false, true);
    }

    boolean isStreamLocked(UUID conversationId) {
        return activeStreams.containsKey(conversationId);
    }

    private void runAgentStream(
            UUID userId,
            boolean canViewCode,
            UUID conversationId,
            ProjectEntity project,
            List<ProjectEntity> scope,
            LlmConfigEntity config,
            String plainApiKey,
            List<MessageEntity> history,
            String question,
            boolean deepThinking,
            String effort,
            dev.langchain4j.data.message.UserMessage input,
            ActiveStream activeStream,
            ScheduledFuture<?> heartbeat,
            boolean continuation
    ) {
        String revision = null;
        try {
            var versions = new java.util.LinkedHashMap<UUID, String>();
            if (!continuation) scope.forEach(member -> versions.put(member.id(), SourceRevision.capture(member)));
            revision = continuation ? history.getLast().sourceRevision() : scopeRevision(scope, versions);
            StreamingChatModel model = effort == null ? chatModelFactory.createStreamingChatModel(config, plainApiKey, LLM_HTTP_TIMEOUT)
                    : chatModelFactory.createStreamingChatModel(config, plainApiKey, LLM_HTTP_TIMEOUT, effort);
            ConsultAgentEngine.AskContext ctx = new ConsultAgentEngine.AskContext(
                    userId, project.id(), conversationId, config, plainApiKey, deepThinking, input,
                    id -> messageRepository.attachment(conversationId, id), project.agentMaxIterations(),
                    scope.stream().map(p -> new ConsultAgentEngine.ToolProject(p.id(), p.name(), Path.of(p.rootPath()))).toList()
            );

            ConsultAgentEngine.AgentEventListener listener = new ConsultAgentEngine.AgentEventListener() {
                @Override
                public void onProgress(int round, int limit) {
                    synchronized (activeStream.sendLock) {
                        activeStream.round = round;
                        activeStream.limit = limit;
                    }
                    sendEventQuietly(activeStream, "progress", Map.of("round", round, "limit", limit));
                }

                @Override
                public void onToolEvent(ToolTraceItem item) {
                    if (!activeStream.cancelled.get()) {
                        synchronized (activeStream.sendLock) { activeStream.trace.put(item.step(), item); }
                        sendEventQuietly(activeStream, "tool", canViewCode ? item : sanitizeToolTraceItem(item));
                    }
                }

                @Override
                public void onClearDraft(ToolTraceItem thoughtStep) {
                    if (!activeStream.cancelled.get()) {
                        synchronized (activeStream.sendLock) {
                            activeStream.draft.setLength(0);
                            activeStream.trace.put(thoughtStep.step(), thoughtStep);
                        }
                        ToolTraceItem safeThought = canViewCode ? thoughtStep : sanitizeToolTraceItem(thoughtStep);
                        sendEventQuietly(activeStream, "clear_draft", Map.of("thought", safeThought));
                    }
                }

                @Override
                public void onDelta(String text) {
                    if (!activeStream.cancelled.get()) {
                        synchronized (activeStream.sendLock) { activeStream.draft.append(text); }
                        sendEventQuietly(activeStream, "delta", Map.of("text", text));
                    }
                }
            };
            ConsultAgentEngine.AgentRunResult result = continuation
                    ? agentEngine.continueAnswer(model, project.name(), project.systemPrompt(), canViewCode, history,
                            history.getLast(), ctx, activeStream.cancelled, listener)
                    : agentEngine.run(model, Path.of(project.rootPath()), project.name(), project.overviewText(),
                            project.systemPrompt(), collectScopeKnowledge(scope), canViewCode, history, question, ctx,
                            activeStream.cancelled, listener);

            String finish = activeStream.cancelled.get() || result.cancelled() ? "CANCELLED" : result.finishReason();
            if (!continuation) {
                scope.forEach(member -> versions.put(member.id(), SourceRevision.finish(member, versions.get(member.id()))));
                revision = scopeRevision(scope, versions);
            }
            messageRepository.saveAnswer(activeStream.answerId, conversationId, result, finish, revision, continuation, activeStream.related);
            var done = new java.util.HashMap<String, Object>();
            done.put("messageId", activeStream.answerId);
            done.put("finishReason", finish);
            done.put("sourceRevision", revision);
            done.put("citations", canViewCode && result.citations() != null ? result.citations() : List.of());
            sendEventQuietly(activeStream, "done", done);
        } catch (Exception ex) {
            String safeErr = SecretSanitizer.sanitize(ex.getMessage() == null ? "问答服务异常" : ex.getMessage(), plainApiKey);
            if (!continuation) {
                ConsultAgentEngine.AgentRunResult partial;
                synchronized (activeStream.sendLock) {
                    String body = activeStream.draft.isEmpty() ? safeErr : activeStream.draft.toString();
                    partial = new ConsultAgentEngine.AgentRunResult(body, List.copyOf(activeStream.trace.values()), List.of(), false);
                }
                try {
                    messageRepository.saveAnswer(activeStream.answerId, conversationId, partial, "ERROR", revision, false, activeStream.related);
                } catch (RuntimeException saveFailure) {
                    org.slf4j.LoggerFactory.getLogger(ConsultService.class).warn("Could not persist failed answer {}", activeStream.answerId);
                }
            }
            sendEventQuietly(activeStream, "error", Map.of("code", "LLM_STREAM_ERROR", "message", safeErr));
        } finally {
            heartbeat.cancel(false);
            activeStreams.remove(conversationId, activeStream);
            try { activeStream.emitter.complete(); } catch (RuntimeException ignored) {}
        }
    }

    private void sendEventQuietly(ActiveStream stream, String eventName, Object payload) {
        if (stream.detached) {
            return;
        }
        synchronized (stream.sendLock) {
            if (stream.detached) {
                return;
            }
            try {
                stream.emitter.send(SseEmitter.event()
                        .name(eventName)
                        .data(payload, MediaType.APPLICATION_JSON));
            } catch (Exception ex) {
                stream.detached = true;
            }
        }
    }

    private void sendHeartbeatQuietly(ActiveStream stream) {
        if (stream.detached) {
            return;
        }
        synchronized (stream.sendLock) {
            if (stream.detached) {
                return;
            }
            try {
                stream.emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (Exception ex) {
                stream.detached = true;
            }
        }
    }

    private ConversationEntity requireOwnedConversation(UUID userId, UUID conversationId) {
        return conversationRepository.findByIdAndUser(conversationId, userId)
                .orElseThrow(() -> AppException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));
    }

    private boolean linkedCodeVisible(UUID id, String role) {
        return projectRepository.findActiveById(id).map(p -> p.allowsCodeLocationsFor(role)).orElse(false);
    }

    private String scopeRevision(List<ProjectEntity> scope, Map<UUID, String> versions) {
        if (scope.size() == 1) return versions.get(scope.getFirst().id());
        return scope.stream().map(p -> p.name() + " · " + java.util.Objects.toString(versions.get(p.id()), "版本未能核实"))
                .collect(java.util.stream.Collectors.joining(" ｜ "));
    }

    private void requireProjectAccess(ProjectEntity project, AuthenticatedUser user) {
        if ("ADMIN".equalsIgnoreCase(roleOf(user))) {
            return;
        }
        if (project.accessScope() == null || ProjectEntity.ACCESS_ALL.equalsIgnoreCase(project.accessScope())) {
            return;
        }
        if (user == null || user.id() == null || !projectRepository.isMember(project.id(), user.id())) {
            throw AppException.forbidden("PROJECT_ACCESS_DENIED", "当前账号无权访问该工程：" + project.name());
        }
    }

    private ProjectEntity requireReadyActiveProject(UUID projectId) {
        ProjectEntity project = projectRepository.findByIdIncludingDeleted(projectId)
                .orElseThrow(() -> AppException.badRequest("PROJECT_NOT_FOUND", "工程不存在：" + projectId));
        if (project.isDeleted()) {
            throw AppException.badRequest("PROJECT_DELETED", project.name() + " 已被移除");
        }
        if (!"READY".equals(project.status())) {
            throw AppException.badRequest("PROJECT_NOT_READY", project.name() + " 尚未就绪（status=" + project.status() + "）");
        }
        return project;
    }

    private String collectScopeKnowledge(List<ProjectEntity> scope) {
        if (scope == null || scope.isEmpty()) {
            return null;
        }
        if (scope.size() == 1) {
            return scope.getFirst().knowledgeNotes();
        }
        StringBuilder sb = new StringBuilder();
        for (ProjectEntity member : scope) {
            if (member.knowledgeNotes() != null && !member.knowledgeNotes().isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append("\n\n");
                }
                sb.append("### 【").append(member.name()).append("】\n").append(member.knowledgeNotes().trim());
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private String roleOf(AuthenticatedUser user) {
        return user != null && user.role() != null ? user.role() : "USER";
    }

    static List<ToolTraceItem> sanitizeToolTrace(List<ToolTraceItem> trace) {
        if (trace == null) {
            return null;
        }
        return trace.stream()
                .map(ConsultService::sanitizeToolTraceItem)
                .toList();
    }

    static ToolTraceItem sanitizeToolTraceItem(ToolTraceItem item) {
        if (item == null) {
            return null;
        }
        String safeArgs = switch (item.tool()) {
            case "search_code" -> "检索工程内容";
            case "find_files" -> "按文件名检索";
            case "read_file" -> "查阅工程模块";
            case "list_dir" -> "浏览工程结构";
            case "git_log" -> "查阅变更历史";
            case "thought" -> "阶段性分析";
            default -> "分析工程信息";
        };
        String safeRes;
        if ("running".equals(item.status())) {
            safeRes = null;
        } else if ("error".equals(item.status())) {
            safeRes = "步骤受限";
        } else if ("thought".equals(item.tool())) {
            safeRes = "已整理阶段分析结论";
        } else {
            safeRes = "已完成";
        }
        return new ToolTraceItem(item.step(), item.tool(), safeArgs, item.status(), safeRes);
    }

    private String deriveAutoTitle(String question) {
        String singleLine = question.replaceAll("\\s+", " ").trim();
        if (singleLine.length() <= AUTO_TITLE_MAX_LEN) {
            return singleLine;
        }
        return singleLine.substring(0, AUTO_TITLE_MAX_LEN);
    }
}
