package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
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
import org.springframework.beans.factory.annotation.Qualifier;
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
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Object sendLock = new Object();

        ActiveStream(SseEmitter emitter) {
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
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.projectRepository = projectRepository;
        this.llmConfigService = llmConfigService;
        this.cryptoService = cryptoService;
        this.chatModelFactory = chatModelFactory;
        this.agentEngine = agentEngine;
        this.toolExecutor = toolExecutor;
        this.consultStreamExecutor = consultStreamExecutor;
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

    public List<MessageDto> listMessages(AuthenticatedUser user, UUID conversationId) {
        ConversationEntity conv = requireOwnedConversation(user.id(), conversationId);
        boolean canViewCode = ProjectEntity.allowsCodeLocations(conv.projectCitationVisibility(), roleOf(user));
        return messageRepository.findByConversationId(conversationId).stream()
                .map(msg -> {
                    MessageDto dto = msg.toDto();
                    if (canViewCode) {
                        return dto;
                    }
                    return new MessageDto(
                            dto.id(),
                            dto.conversationId(),
                            dto.role(),
                            dto.content(),
                            sanitizeToolTrace(dto.toolTrace()),
                            List.of(),
                            dto.createdAt()
                    );
                })
                .toList();
    }

    public ProjectFileViewDto readProjectFile(
            AuthenticatedUser user,
            UUID projectId,
            String path,
            Integer startLine,
            Integer endLine
    ) {
        ProjectEntity project = requireReadyActiveProject(projectId);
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
            HttpServletResponse response
    ) {
        UUID userId = user.id();
        String userRole = roleOf(user);
        ConversationEntity conversation = requireOwnedConversation(userId, conversationId);
        ProjectEntity project = requireReadyActiveProject(conversation.projectId());
        boolean canViewCode = project.allowsCodeLocationsFor(userRole);

        if (rawQuestion == null || rawQuestion.isBlank()) {
            throw AppException.badRequest("EMPTY_QUESTION", "提问内容不能为空");
        }
        String question = rawQuestion.trim();

        LlmConfigEntity config = llmConfigService.resolveActiveConfigForProject(project.llmConfigId());
        String plainApiKey = cryptoService.decrypt(config.apiKeyEnc());

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        ActiveStream activeStream = new ActiveStream(emitter);
        if (activeStreams.putIfAbsent(conversationId, activeStream) != null) {
            throw AppException.conflict("CONVERSATION_BUSY", "当前会话正在生成回答，请等待完成或点击停止生成");
        }

        List<MessageEntity> historyBeforeTurn;
        try {
            historyBeforeTurn = messageRepository.findByConversationId(conversationId);
            messageRepository.insert(
                    UUID.randomUUID(),
                    conversationId,
                    "user",
                    question,
                    null,
                    null,
                    OffsetDateTime.now(ZoneOffset.UTC)
            );
            if (DEFAULT_TITLE.equals(conversation.title())) {
                conversationRepository.updateTitle(conversationId, deriveAutoTitle(question));
            }
        } catch (RuntimeException ex) {
            activeStreams.remove(conversationId, activeStream);
            throw ex;
        }

        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
            response.setHeader("Cache-Control", "no-cache, no-transform");
        }

        Runnable cleanup = () -> {
            activeStream.cancelled.set(true);
            activeStreams.remove(conversationId, activeStream);
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(err -> cleanup.run());

        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                () -> sendHeartbeatQuietly(activeStream),
                HEARTBEAT_INTERVAL_SECONDS,
                HEARTBEAT_INTERVAL_SECONDS,
                TimeUnit.SECONDS
        );

        consultStreamExecutor.execute(() -> runAgentStream(
                userId, canViewCode, conversationId, project, config, plainApiKey, historyBeforeTurn, question, deepThinking, activeStream, heartbeat
        ));

        return emitter;
    }

    public boolean cancelStream(UUID userId, UUID conversationId) {
        requireOwnedConversation(userId, conversationId);
        return cancelStreamInternal(conversationId);
    }

    boolean cancelStreamInternal(UUID conversationId) {
        ActiveStream existing = activeStreams.remove(conversationId);
        if (existing == null) {
            return false;
        }
        existing.cancelled.set(true);
        try {
            existing.emitter.complete();
        } catch (Exception ignored) {
        }
        return true;
    }

    boolean isStreamLocked(UUID conversationId) {
        return activeStreams.containsKey(conversationId);
    }

    private void runAgentStream(
            UUID userId,
            boolean canViewCode,
            UUID conversationId,
            ProjectEntity project,
            LlmConfigEntity config,
            String plainApiKey,
            List<MessageEntity> history,
            String question,
            boolean deepThinking,
            ActiveStream activeStream,
            ScheduledFuture<?> heartbeat
    ) {
        try {
            StreamingChatModel model = chatModelFactory.createStreamingChatModel(config, plainApiKey, LLM_HTTP_TIMEOUT);
            ConsultAgentEngine.AskContext ctx = new ConsultAgentEngine.AskContext(
                    userId, project.id(), conversationId, config, plainApiKey, deepThinking
            );

            ConsultAgentEngine.AgentRunResult result = agentEngine.run(
                    model,
                    Path.of(project.rootPath()),
                    project.name(),
                    project.overviewText(),
                    project.systemPrompt(),
                    canViewCode,
                    history,
                    question,
                    ctx,
                    activeStream.cancelled,
                    new ConsultAgentEngine.AgentEventListener() {
                        @Override
                        public void onToolEvent(ToolTraceItem item) {
                            if (!activeStream.cancelled.get()) {
                                sendEventQuietly(activeStream, "tool", canViewCode ? item : sanitizeToolTraceItem(item));
                            }
                        }

                        @Override
                        public void onClearDraft(ToolTraceItem thoughtStep) {
                            if (!activeStream.cancelled.get()) {
                                ToolTraceItem safeThought = canViewCode ? thoughtStep : sanitizeToolTraceItem(thoughtStep);
                                sendEventQuietly(activeStream, "clear_draft", Map.of("thought", safeThought));
                            }
                        }

                        @Override
                        public void onDelta(String text) {
                            if (!activeStream.cancelled.get()) {
                                sendEventQuietly(activeStream, "delta", Map.of("text", text));
                            }
                        }
                    }
            );

            if (activeStream.cancelled.get() || result.cancelled()) {
                if (result.answerText() != null && !result.answerText().isBlank()) {
                    messageRepository.insert(
                            UUID.randomUUID(),
                            conversationId,
                            "assistant",
                            result.answerText(),
                            result.toolTrace(),
                            result.citations(),
                            OffsetDateTime.now(ZoneOffset.UTC)
                    );
                }
                return;
            }

            UUID assistantMsgId = UUID.randomUUID();
            messageRepository.insert(
                    assistantMsgId,
                    conversationId,
                    "assistant",
                    result.answerText(),
                    result.toolTrace(),
                    result.citations(),
                    OffsetDateTime.now(ZoneOffset.UTC)
            );

            sendEventQuietly(activeStream, "done", Map.of(
                    "messageId", assistantMsgId.toString(),
                    "citations", canViewCode ? result.citations() : List.of()
            ));
            activeStream.emitter.complete();
        } catch (Exception ex) {
            if (!activeStream.cancelled.get()) {
                String safeErr = SecretSanitizer.sanitize(
                        ex.getMessage() != null && !ex.getMessage().isBlank() ? ex.getMessage() : "问答服务异常",
                        plainApiKey
                );
                sendEventQuietly(activeStream, "error", Map.of(
                        "code", "LLM_STREAM_ERROR",
                        "message", safeErr
                ));
                try {
                    activeStream.emitter.complete();
                } catch (Exception ignored) {
                }
            }
        } finally {
            heartbeat.cancel(false);
            activeStreams.remove(conversationId, activeStream);
        }
    }

    private void sendEventQuietly(ActiveStream stream, String eventName, Object payload) {
        if (stream.cancelled.get()) {
            return;
        }
        synchronized (stream.sendLock) {
            if (stream.cancelled.get()) {
                return;
            }
            try {
                stream.emitter.send(SseEmitter.event()
                        .name(eventName)
                        .data(payload, MediaType.APPLICATION_JSON));
            } catch (Exception ex) {
                stream.cancelled.set(true);
            }
        }
    }

    private void sendHeartbeatQuietly(ActiveStream stream) {
        if (stream.cancelled.get()) {
            return;
        }
        synchronized (stream.sendLock) {
            if (stream.cancelled.get()) {
                return;
            }
            try {
                stream.emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (Exception ex) {
                stream.cancelled.set(true);
            }
        }
    }

    private ConversationEntity requireOwnedConversation(UUID userId, UUID conversationId) {
        return conversationRepository.findByIdAndUser(conversationId, userId)
                .orElseThrow(() -> AppException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));
    }

    private ProjectEntity requireReadyActiveProject(UUID projectId) {
        ProjectEntity project = projectRepository.findByIdIncludingDeleted(projectId)
                .orElseThrow(() -> AppException.badRequest("PROJECT_NOT_FOUND", "工程不存在"));
        if (project.isDeleted()) {
            throw AppException.badRequest("PROJECT_DELETED", "工程已被管理员移除，历史会话仅限只读浏览");
        }
        if (!"READY".equals(project.status())) {
            throw AppException.badRequest("PROJECT_NOT_READY", "工程当前尚未就绪（status=" + project.status() + "）");
        }
        return project;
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
            case "read_file" -> "查阅工程模块";
            case "list_dir" -> "浏览工程结构";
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
