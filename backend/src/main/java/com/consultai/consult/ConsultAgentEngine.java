package com.consultai.consult;

import com.consultai.common.AppException;
import com.consultai.config.AppProperties;
import com.consultai.crypto.SecretSanitizer;
import com.consultai.llm.LlmConfigEntity;
import com.consultai.logging.CallLogEntry;
import com.consultai.logging.CallLogRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Controlled {@link StreamingChatModel} Agent loop supporting read-only tools, iteration cap wrap-up,
 * cancellation, citation tracking, and per-turn request-scoped call logging.
 */
@Component
public class ConsultAgentEngine {

    private static final long SINGLE_TURN_TIMEOUT_MS = 125_000L;
    private static final int MAX_RESULT_SUMMARY_CHARS = 180;
    private static final int MAX_ERROR_CHARS = 500;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    public record ToolProject(UUID id, String name, Path root) {}

    public record AskContext(
            UUID userId,
            UUID projectId,
            UUID conversationId,
            LlmConfigEntity config,
            String plainApiKey,
            boolean deepThinking,
            UserMessage input,
            java.util.function.Function<UUID, ChatAttachment> historyAttachment,
            Integer agentMaxIterations,
            List<ToolProject> projects
    ) {
        public AskContext(UUID userId, UUID projectId, UUID conversationId, LlmConfigEntity config, String plainApiKey,
                boolean deepThinking, UserMessage input, java.util.function.Function<UUID, ChatAttachment> historyAttachment,
                Integer agentMaxIterations) {
            this(userId, projectId, conversationId, config, plainApiKey, deepThinking, input, historyAttachment,
                    agentMaxIterations, List.of());
        }
    }

    public record AgentRunResult(
            String answerText,
            List<ToolTraceItem> toolTrace,
            List<FileCitation> citations,
            boolean cancelled,
            String finishReason
    ) {
        public AgentRunResult(String answerText, List<ToolTraceItem> tools, List<FileCitation> citations, boolean cancelled) {
            this(answerText, tools, citations, cancelled, cancelled ? "CANCELLED" : "STOP");
        }
    }

    public interface AgentEventListener {
        void onToolEvent(ToolTraceItem item);

        default void onClearDraft(ToolTraceItem thoughtStep) {
        }

        default void onProgress(int round, int limit) {}

        void onDelta(String text);
    }

    private final CodeToolExecutor toolExecutor;
    private final ConversationContextPruner pruner;
    private final CallLogRepository callLogRepository;
    private final ObjectMapper objectMapper;
    private final int defaultMaxIterations;

    public ConsultAgentEngine(
            CodeToolExecutor toolExecutor,
            ConversationContextPruner pruner,
            CallLogRepository callLogRepository,
            ObjectMapper objectMapper,
            AppProperties properties
    ) {
        this.toolExecutor = toolExecutor;
        this.pruner = pruner;
        this.callLogRepository = callLogRepository;
        this.objectMapper = objectMapper;
        this.defaultMaxIterations = Math.max(1, properties.getAgentMaxIterations());
    }

    public AgentRunResult run(
            StreamingChatModel model,
            Path projectRoot,
            String projectName,
            String projectOverview,
            List<MessageEntity> history,
            String question,
            AskContext ctx,
            AtomicBoolean cancelled,
            AgentEventListener listener
    ) {
        return run(
                model, projectRoot, projectName, projectOverview,
                null, true, history, question, ctx, cancelled, listener
        );
    }

    public AgentRunResult run(
            StreamingChatModel model,
            Path projectRoot,
            String projectName,
            String projectOverview,
            String projectSystemPrompt,
            boolean canViewCode,
            List<MessageEntity> history,
            String question,
            AskContext ctx,
            AtomicBoolean cancelled,
            AgentEventListener listener
    ) {
        return run(
                model, projectRoot, projectName, projectOverview,
                projectSystemPrompt, null, canViewCode, history, question, ctx, cancelled, listener
        );
    }

    public AgentRunResult run(
            StreamingChatModel model,
            Path projectRoot,
            String projectName,
            String projectOverview,
            String projectSystemPrompt,
            String knowledgeNotes,
            boolean canViewCode,
            List<MessageEntity> history,
            String question,
            AskContext ctx,
            AtomicBoolean cancelled,
            AgentEventListener listener
    ) {
        List<ChatMessage> messages = new ArrayList<>();
        var prompt = pruner.buildSystemPrompt(projectName, projectOverview, projectSystemPrompt, knowledgeNotes, canViewCode);
        boolean joint = ctx.projects().size() > 1;
        if (joint) {
            prompt = dev.langchain4j.data.message.SystemMessage.from(prompt.text()
                    + "\n本轮是联合分析。每个工具描述标明所属工程，仅检索本轮所选工程。用接口、事件、配置键等共同标识核对调用双方。"
                    + "按工程区分证据，区分源码已验证的连接和仍需运行日志确认的推断。");
        }
        messages.add(prompt);
        var referenced = ChatAttachment.references(question, history, ctx.historyAttachment(), ctx.input());
        messages.addAll(pruner.pruneHistory(history, referenced.isEmpty() && ctx.input() == null ? ctx.historyAttachment() : null));
        UserMessage current = ctx.input() == null ? UserMessage.from(question) : ctx.input();
        if (!referenced.isEmpty()) {
            var contents = new ArrayList<>(current.contents());
            referenced.forEach(file -> contents.addAll(file.toMessage("").contents()));
            current = UserMessage.from(contents);
        }
        messages.add(current);

        var baseSpecs = toolExecutor.toolSpecifications();
        List<ToolSpecification> toolSpecs = new ArrayList<>();
        Map<String, ToolProject> targets = new java.util.HashMap<>();
        Map<String, String> operations = new java.util.HashMap<>();
        if (joint) {
            for (int i = 0; i < ctx.projects().size(); i++) {
                ToolProject target = ctx.projects().get(i);
                for (var spec : baseSpecs) {
                    String name = spec.name() + "_p" + (i + 1);
                    targets.put(name, target);
                    operations.put(name, spec.name());
                    toolSpecs.add(ToolSpecification.builder().name(name).description("工程「" + target.name()
                            + "」 " + spec.description()).parameters(spec.parameters()).build());
                }
            }
        } else {
            toolSpecs.addAll(baseSpecs);
        }
        List<ToolTraceItem> toolTrace = new ArrayList<>();
        CitationCollector citationCollector = new CitationCollector();
        StringBuilder answerBuilder = new StringBuilder();
        java.util.Set<String> executedToolKeys = new java.util.HashSet<>();
        int stepCounter = 0;

        if (ctx.deepThinking() && !cancelled.get()) {
            int step = ++stepCounter;
            listener.onToolEvent(new ToolTraceItem(step, "thought", "制定源码核查计划", "running", null));
            List<ChatMessage> planningMessages = new ArrayList<>(messages);
            planningMessages.add(UserMessage.from("针对刚才的问题，列出最多三项需要用源码核实的具体事项。只列核查目标，暂不作答。"));
            StringBuilder planText = new StringBuilder();
            ChatResponse plan = invokeStreamingTurn(model, planningMessages, List.of(), ctx, cancelled,
                    ignored -> {}, planText);
            if (cancelled.get()) {
                return new AgentRunResult("", List.of(), List.of(), true);
            }
            String checklist = plan != null && plan.aiMessage() != null && plan.aiMessage().text() != null
                    ? plan.aiMessage().text() : planText.toString();
            messages.add(AiMessage.from("待核查事项：" + truncate(checklist, 1200)));
            messages.add(UserMessage.from("结合原问题逐项核查上述事项，交叉验证关键调用和边界条件，再给出回答。"));
            ToolTraceItem planned = new ToolTraceItem(step, "thought", "制定源码核查计划", "done", "开始核查工程实现");
            toolTrace.add(planned);
            listener.onToolEvent(planned);
        }

        int maxIterations = ctx.agentMaxIterations() == null ? defaultMaxIterations : ctx.agentMaxIterations();
        for (int iter = 0; iter < maxIterations; iter++) {
            if (cancelled.get()) {
                return new AgentRunResult(answerBuilder.toString(), List.copyOf(toolTrace), citationCollector.toCitations(), true);
            }

            listener.onProgress(iter + 1, maxIterations);
            if (iter > 0 && iter == maxIterations - Math.min(3, Math.max(1, maxIterations / 5))) {
                messages.add(UserMessage.from("剩余 " + (maxIterations - iter)
                        + " 轮检索。聚焦尚未验证且会改变结论的关键问题，避免重复搜索；证据充分即可作答。"));
            }
            StringBuilder turnText = new StringBuilder();
            ChatResponse response = invokeStreamingTurn(
                    model, TurnContextCompactor.compact(messages), toolSpecs, ctx, cancelled, listener::onDelta, turnText
            );
            if (cancelled.get()) {
                answerBuilder.append(turnText);
                return new AgentRunResult(answerBuilder.toString(), List.copyOf(toolTrace), citationCollector.toCitations(), true);
            }

            AiMessage aiMessage = response != null ? response.aiMessage() : null;
            if ("LENGTH".equals(finishReason(response)) || aiMessage == null || !aiMessage.hasToolExecutionRequests()) {
                String finalChunk = emitMissingFallbackText(turnText, aiMessage, listener);
                answerBuilder.append(finalChunk);
                return new AgentRunResult(answerBuilder.toString(), List.copyOf(toolTrace), citationCollector.toCitations(), false, finishReason(response));
            }

            // If the LLM emitted intermediate prose before invoking tools, fold it into the collapsed
            // thought trace and instruct listeners to clear the temporary answer draft.
            if (!turnText.isEmpty() && !turnText.toString().isBlank()) {
                stepCounter++;
                ToolTraceItem thoughtStep = new ToolTraceItem(
                        stepCounter,
                        "thought",
                        "阶段性分析",
                        "done",
                        truncate(turnText.toString().trim(), 400)
                );
                toolTrace.add(thoughtStep);
                listener.onClearDraft(thoughtStep);
            }

            messages.add(aiMessage);

            for (ToolExecutionRequest req : aiMessage.toolExecutionRequests()) {
                if (cancelled.get()) {
                    return new AgentRunResult(answerBuilder.toString(), List.copyOf(toolTrace), citationCollector.toCitations(), true);
                }

                stepCounter++;
                ToolProject target = targets.get(req.name());
                String toolName = operations.getOrDefault(req.name(), req.name());
                Map<String, Object> args = parseArgs(req.arguments());
                String rawArgsSummary = summarizeArgs(toolName, args);
                String argsSummary = (target == null ? "" : "【" + target.name() + "】") + rawArgsSummary;
                String callKey = (target == null ? "" : target.id().toString()) + "|" + toolName + "|" + rawArgsSummary;

                listener.onToolEvent(new ToolTraceItem(stepCounter, toolName, argsSummary, "running", null));

                String toolResult;
                String status = "done";
                String resultSummary;
                if (executedToolKeys.contains(callKey)) {
                    toolResult = "提示：本轮已执行过相同的只读查询（" + rawArgsSummary + "），请直接复用前文结果或更换关键词、路径或行号区间，避免重复查询。";
                    resultSummary = "已跳过重复查询";
                } else {
                    try {
                        if (joint && target == null) throw AppException.badRequest("UNKNOWN_TOOL", "请使用本轮所选工程对应的工具");
                        toolResult = executeSingleTool(target == null ? projectRoot : target.root(), toolName, args, citationCollector, target);
                        if (target != null) toolResult = "工程：" + target.name() + "\n" + toolResult;
                        resultSummary = summarizeResult(toolResult);
                        executedToolKeys.add(callKey);
                    } catch (Exception ex) {
                        status = "error";
                        String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                        toolResult = "工具执行失败：" + msg;
                        resultSummary = summarizeResult(toolResult);
                    }
                }

                ToolTraceItem doneItem = new ToolTraceItem(stepCounter, toolName, argsSummary, status, resultSummary);
                toolTrace.add(doneItem);
                listener.onToolEvent(doneItem);

                messages.add(ToolExecutionResultMessage.from(req, toolResult));
            }
        }

        if (cancelled.get()) {
            return new AgentRunResult(answerBuilder.toString(), List.copyOf(toolTrace), citationCollector.toCitations(), true);
        }

        // Reached maxIterations: force final answer with ZERO tool specifications
        messages.add(UserMessage.from(
                "[系统提示] 工具调用次数已达上限（" + maxIterations
                        + " 轮），请立即停止调用任何工具，仅基于目前已读取的代码信息给出回答，并明确说明信息可能不完整。"
        ));
        StringBuilder wrapupText = new StringBuilder();
        ChatResponse finalResp = invokeStreamingTurn(
                model, TurnContextCompactor.compact(messages), List.of(), ctx, cancelled, listener::onDelta, wrapupText
        );
        AiMessage finalAi = finalResp != null ? finalResp.aiMessage() : null;
        String finalChunk = emitMissingFallbackText(wrapupText, finalAi, listener);
        answerBuilder.append(finalChunk);

        return new AgentRunResult(
                answerBuilder.toString(),
                List.copyOf(toolTrace),
                citationCollector.toCitations(),
                cancelled.get(), finishReason(finalResp)
        );
    }

    private static String finishReason(ChatResponse response) {
        return response != null && response.finishReason() != null ? response.finishReason().name() : "UNKNOWN";
    }

    public AgentRunResult continueAnswer(StreamingChatModel model, String projectName, String projectPrompt,
            boolean canViewCode, List<MessageEntity> history, MessageEntity original, AskContext ctx,
            AtomicBoolean cancelled, AgentEventListener listener) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(pruner.buildSystemPrompt(projectName, null, projectPrompt, canViewCode));
        messages.addAll(pruner.pruneHistory(history.subList(0, history.size() - 1), ctx.historyAttachment()));
        if (!original.content().isBlank()) messages.add(AiMessage.from(original.content()));
        messages.add(UserMessage.from("上条回答因输出长度限制而中断。从最后一个字符之后直接续写，保持代码块与段落连贯，不重复已有文字、开头或代码围栏。"));
        var text = new StringBuilder();
        ChatResponse response = invokeStreamingTurn(model, messages, List.of(), ctx, cancelled, listener::onDelta, text);
        String suffix = emitMissingFallbackText(text, response != null ? response.aiMessage() : null, listener);
        return new AgentRunResult(original.content() + suffix, original.toolTrace(), original.citations(),
                cancelled.get(), finishReason(response));
    }

    private ChatResponse invokeStreamingTurn(
            StreamingChatModel model,
            List<ChatMessage> messages,
            List<ToolSpecification> toolSpecs,
            AskContext ctx,
            AtomicBoolean cancelled,
            Consumer<String> onDelta,
            StringBuilder turnTextBuffer
    ) {
        long startNs = System.nanoTime();
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();

        ChatRequest.Builder reqBuilder = ChatRequest.builder().messages(messages);
        if (toolSpecs != null && !toolSpecs.isEmpty()) {
            reqBuilder.toolSpecifications(toolSpecs);
        }

        model.chat(reqBuilder.build(), new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partialResponse) {
                if (cancelled.get() || partialResponse == null || partialResponse.isEmpty()) {
                    return;
                }
                turnTextBuffer.append(partialResponse);
                onDelta.accept(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                future.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                future.completeExceptionally(error);
            }
        });

        try {
            ChatResponse response = awaitWithCancellation(future, cancelled, startNs);
            TokenUsage usage = response != null ? response.tokenUsage() : null;
            Integer promptTokens = usage != null ? usage.inputTokenCount() : null;
            Integer completionTokens = usage != null ? usage.outputTokenCount() : null;
            recordCallLog(ctx, promptTokens, completionTokens, elapsedMs(startNs), "LENGTH".equals(finishReason(response)) ? "TRUNCATED" : "SUCCESS", null);
            return response;
        } catch (CancellationException ex) {
            recordCallLog(ctx, null, null, elapsedMs(startNs), "FAILED", "已取消生成");
            return null;
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            String safeErr = truncate(SecretSanitizer.sanitize(extractReason(cause), ctx.plainApiKey()), MAX_ERROR_CHARS);
            recordCallLog(ctx, null, null, elapsedMs(startNs), "FAILED", safeErr);
            throw new IllegalStateException(safeErr, cause);
        } catch (Exception ex) {
            String safeErr = truncate(SecretSanitizer.sanitize(extractReason(ex), ctx.plainApiKey()), MAX_ERROR_CHARS);
            recordCallLog(ctx, null, null, elapsedMs(startNs), "FAILED", safeErr);
            throw new IllegalStateException(safeErr, ex);
        }
    }

    private ChatResponse awaitWithCancellation(
            CompletableFuture<ChatResponse> future,
            AtomicBoolean cancelled,
            long startNs
    ) throws ExecutionException, InterruptedException {
        while (true) {
            if (cancelled.get()) {
                future.cancel(true);
                throw new CancellationException("Cancelled");
            }
            try {
                return future.get(200, TimeUnit.MILLISECONDS);
            } catch (TimeoutException ignored) {
                if (elapsedMs(startNs) > SINGLE_TURN_TIMEOUT_MS) {
                    future.cancel(true);
                    throw new IllegalStateException("模型响应超时");
                }
            }
        }
    }

    private void recordCallLog(
            AskContext ctx,
            Integer promptTokens,
            Integer completionTokens,
            long latencyMs,
            String status,
            String error
    ) {
        callLogRepository.insert(new CallLogEntry(
                UUID.randomUUID(),
                "ASK",
                ctx.userId(),
                ctx.projectId(),
                ctx.conversationId(),
                ctx.config().id(),
                ctx.config().modelName(),
                ctx.config().protocol(),
                promptTokens,
                completionTokens,
                latencyMs,
                status,
                error,
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    private String emitMissingFallbackText(
            StringBuilder streamedBuffer,
            AiMessage aiMessage,
            AgentEventListener listener
    ) {
        if (!streamedBuffer.isEmpty()) {
            return streamedBuffer.toString();
        }
        if (aiMessage != null && aiMessage.text() != null && !aiMessage.text().isEmpty()) {
            listener.onDelta(aiMessage.text());
            return aiMessage.text();
        }
        return "";
    }

    private String executeSingleTool(
            Path projectRoot,
            String toolName,
            Map<String, Object> args,
            CitationCollector citationCollector, ToolProject target
    ) {
        return switch (toolName) {
            case "list_dir" -> toolExecutor.listDir(
                    projectRoot,
                    asString(args.get("path")),
                    asInteger(args.get("depth"))
            );
            case "read_file" -> {
                ProjectFileViewDto view = toolExecutor.readFile(
                        projectRoot,
                        asString(args.get("path")),
                        asInteger(args.get("startLine")),
                        asInteger(args.get("endLine"))
                );
                if (!view.binary() && view.totalLines() > 0 && view.endLine() >= view.startLine()) {
                    citationCollector.recordRead(view.path(), view.startLine(), view.endLine(),
                            target == null ? null : target.id(), target == null ? null : target.name());
                }
                yield toolExecutor.formatReadFileForTool(view);
            }
            case "search_code" -> toolExecutor.searchCode(
                    projectRoot,
                    asString(args.get("pattern")),
                    asString(args.get("glob"))
            );
            case "find_files" -> toolExecutor.findFiles(
                    projectRoot,
                    asString(args.get("glob")),
                    asString(args.get("path"))
            );
            case "git_log" -> toolExecutor.gitLog(
                    projectRoot,
                    asString(args.get("path")),
                    asInteger(args.get("limit"))
            );
            default -> throw AppException.badRequest("UNKNOWN_TOOL", "未知只读工具: " + toolName);
        };
    }

    private Map<String, Object> parseArgs(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(rawJson, MAP_TYPE);
            return parsed != null ? parsed : Map.of();
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private String summarizeArgs(String toolName, Map<String, Object> args) {
        return switch (toolName) {
            case "search_code" -> {
                String pattern = asString(args.get("pattern"));
                String glob = asString(args.get("glob"));
                yield "pattern=\"" + (pattern != null ? pattern : "") + "\""
                        + (glob != null && !glob.isBlank() ? ", glob=\"" + glob + "\"" : "");
            }
            case "read_file" -> {
                String path = asString(args.get("path"));
                Integer s = asInteger(args.get("startLine"));
                Integer e = asInteger(args.get("endLine"));
                String lines = (s != null || e != null)
                        ? " (" + (s != null ? s : 1) + "-" + (e != null ? e : "...") + ")"
                        : "";
                yield "path=\"" + (path != null ? path : "") + "\"" + lines;
            }
            case "list_dir" -> {
                String path = asString(args.get("path"));
                Integer depth = asInteger(args.get("depth"));
                yield "path=\"" + (path != null && !path.isBlank() ? path : ".") + "\""
                        + (depth != null ? ", depth=" + depth : "");
            }
            case "find_files" -> {
                String glob = asString(args.get("glob"));
                String path = asString(args.get("path"));
                yield "glob=\"" + (glob != null ? glob : "") + "\""
                        + (path != null && !path.isBlank() ? ", path=\"" + path + "\"" : "");
            }
            case "git_log" -> {
                String path = asString(args.get("path"));
                Integer limit = asInteger(args.get("limit"));
                yield "path=\"" + (path != null && !path.isBlank() ? path : ".") + "\""
                        + (limit != null ? ", limit=" + limit : "");
            }
            default -> args.toString();
        };
    }

    private String summarizeResult(String text) {
        if (text == null || text.isBlank()) {
            return "空";
        }
        String firstLine = text.replace("\r", "").split("\n", 2)[0];
        return truncate(firstLine, MAX_RESULT_SUMMARY_CHARS);
    }

    private String asString(Object val) {
        return val != null ? String.valueOf(val) : null;
    }

    private Integer asInteger(Object val) {
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private long elapsedMs(long startNs) {
        return Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
    }

    private String extractReason(Throwable ex) {
        Throwable cur = ex;
        String msg = ex.getMessage();
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                msg = cur.getMessage();
            }
        }
        return msg != null && !msg.isBlank() ? msg : ex.getClass().getSimpleName();
    }

    private String truncate(String val, int maxLen) {
        if (val == null || val.length() <= maxLen) {
            return val;
        }
        return val.substring(0, maxLen) + "...";
    }
}
