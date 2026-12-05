package com.consultai.project;

import com.consultai.common.AppException;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.crypto.SecretSanitizer;
import com.consultai.llm.ChatModelFactory;
import com.consultai.llm.LlmConfigEntity;
import com.consultai.llm.LlmConfigService;
import com.consultai.logging.CallLogEntry;
import com.consultai.logging.CallLogRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates or refines per-project system prompts, supplementary knowledge drafts, and quick prompt templates
 * using project overview context and the bound/default LLM.
 */
@Service
public class ProjectPromptGeneratorService {

    public static final String TARGET_SYSTEM_PROMPT = "SYSTEM_PROMPT";
    public static final String TARGET_KNOWLEDGE_NOTES = "KNOWLEDGE_NOTES";
    public static final String TARGET_QUICK_PROMPTS = "QUICK_PROMPTS";

    private static final Set<String> VALID_TARGETS = Set.of(
            TARGET_SYSTEM_PROMPT,
            TARGET_KNOWLEDGE_NOTES,
            TARGET_QUICK_PROMPTS
    );
    private static final Set<String> VALID_PRESETS = Set.of(
            "BALANCED",
            "BUSINESS",
            "DEVELOPER",
            "MIGRATION"
    );

    private static final Duration MODEL_HTTP_TIMEOUT = Duration.ofSeconds(90);
    private static final long FUTURE_TIMEOUT_SECONDS = 95L;
    private static final int MAX_OVERVIEW_CONTEXT_CHARS = 8_000;
    private static final int MAX_SYSTEM_PROMPT_CHARS = 8_000;
    private static final int MAX_KNOWLEDGE_NOTES_CHARS = 16_000;
    private static final int MAX_QUICK_PROMPTS = 8;
    private static final int MAX_QUICK_PROMPT_TITLE_CHARS = 40;
    private static final int MAX_QUICK_PROMPT_BODY_CHARS = 2_000;
    private static final int MAX_ERROR_LENGTH = 500;

    private static final Pattern THINK_BLOCK = Pattern.compile("(?is)<think>.*?</think>");
    private static final Pattern OPEN_THINK_TAIL = Pattern.compile("(?is)<think>.*$");
    private static final Pattern FENCED_JSON = Pattern.compile("(?is)```(?:json)?\\s*(\\{.*?})\\s*```");

    private final ProjectRepository projectRepository;
    private final ProjectOverviewGenerator overviewGenerator;
    private final LlmConfigService llmConfigService;
    private final SecretCryptoService cryptoService;
    private final ChatModelFactory chatModelFactory;
    private final CallLogRepository callLogRepository;
    private final ObjectMapper objectMapper;

    public ProjectPromptGeneratorService(
            ProjectRepository projectRepository,
            ProjectOverviewGenerator overviewGenerator,
            LlmConfigService llmConfigService,
            SecretCryptoService cryptoService,
            ChatModelFactory chatModelFactory,
            CallLogRepository callLogRepository,
            ObjectMapper objectMapper
    ) {
        this.projectRepository = projectRepository;
        this.overviewGenerator = overviewGenerator;
        this.llmConfigService = llmConfigService;
        this.cryptoService = cryptoService;
        this.chatModelFactory = chatModelFactory;
        this.callLogRepository = callLogRepository;
        this.objectMapper = objectMapper;
    }

    public GenerateProjectPromptsResponse generateForProject(
            UUID projectId,
            GenerateProjectPromptsRequest req,
            UUID operatorUserId
    ) {
        ProjectEntity project = projectRepository.findActiveById(projectId)
                .orElseThrow(() -> AppException.notFound("PROJECT_NOT_FOUND", "工程不存在"));
        return generateInternal(project, req, operatorUserId);
    }

    public GenerateProjectPromptsResponse generateForDraft(
            GenerateProjectPromptsRequest req,
            UUID operatorUserId
    ) {
        if (req == null || req.draftName() == null || req.draftName().isBlank()) {
            throw AppException.badRequest("INVALID_PROJECT_NAME", "请先填写工程名称再使用 AI 生成");
        }
        return generateInternal(null, req, operatorUserId);
    }

    private GenerateProjectPromptsResponse generateInternal(
            ProjectEntity project,
            GenerateProjectPromptsRequest rawReq,
            UUID operatorUserId
    ) {
        GenerateProjectPromptsRequest req = rawReq != null ? rawReq
                : new GenerateProjectPromptsRequest(null, null, null, null, null, null, null, null, null, null);
        Set<String> targets = normalizeTargets(req.targets());
        String preset = normalizePreset(req.preset());

        UUID effectiveConfigId = req.llmConfigId() != null
                ? req.llmConfigId()
                : (project != null ? project.llmConfigId() : null);
        LlmConfigEntity config = llmConfigService.resolveActiveConfigForProject(effectiveConfigId);
        String plainApiKey = cryptoService.decrypt(config.apiKeyEnc());

        String projectName = nonBlankOrElse(req.draftName(), project != null ? project.name() : "未命名工程");
        String projectDesc = nonBlankOrElse(req.draftDescription(), project != null ? project.description() : null);
        String overview = resolveOverviewContext(project);

        List<ChatMessage> messages = List.of(
                SystemMessage.from(buildSystemInstruction(targets, preset)),
                UserMessage.from(buildUserPrompt(projectName, projectDesc, overview, targets, preset, req))
        );

        long startNanos = System.nanoTime();
        ChatResponse response;
        String streamedText;
        try {
            StreamingChatModel model = chatModelFactory.createStreamingChatModel(config, plainApiKey, MODEL_HTTP_TIMEOUT);
            CompletableFuture<StreamOutcome> future = new CompletableFuture<>();
            StringBuilder buffer = new StringBuilder();
            model.chat(ChatRequest.builder().messages(messages).build(), new StreamingChatResponseHandler() {
                @Override
                public void onPartialResponse(String partialResponse) {
                    if (partialResponse != null) {
                        buffer.append(partialResponse);
                    }
                }

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    future.complete(new StreamOutcome(completeResponse, buffer.toString()));
                }

                @Override
                public void onError(Throwable error) {
                    future.completeExceptionally(error);
                }
            });
            StreamOutcome outcome = future.get(FUTURE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            response = outcome.response();
            streamedText = outcome.streamedText();
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String safeErr = sanitizeError(ex, plainApiKey);
            recordLog(config, operatorUserId, project != null ? project.id() : null, null, null, latencyMs, "FAILED", safeErr);
            throw new AppException(HttpStatus.BAD_GATEWAY, "PROMPT_GENERATION_FAILED", "AI 生成提示词失败：" + safeErr);
        }

        long latencyMs = elapsedMs(startNanos);
        TokenUsage usage = response != null ? response.tokenUsage() : null;
        Integer promptTokens = usage != null ? usage.inputTokenCount() : null;
        Integer completionTokens = usage != null ? usage.outputTokenCount() : null;

        String rawText = streamedText;
        if ((rawText == null || rawText.isBlank())
                && response != null && response.aiMessage() != null && response.aiMessage().text() != null) {
            rawText = response.aiMessage().text();
        }

        try {
            ParsedDraft parsed = parseOutput(rawText, targets);
            recordLog(config, operatorUserId, project != null ? project.id() : null,
                    promptTokens, completionTokens, latencyMs, "SUCCESS", null);
            return new GenerateProjectPromptsResponse(
                    parsed.systemPrompt(),
                    parsed.knowledgeNotes(),
                    parsed.quickPrompts(),
                    config.modelName(),
                    latencyMs
            );
        } catch (AppException parseEx) {
            recordLog(config, operatorUserId, project != null ? project.id() : null,
                    promptTokens, completionTokens, latencyMs, "FAILED", parseEx.getMessage());
            throw parseEx;
        }
    }

    private Set<String> normalizeTargets(List<String> rawTargets) {
        if (rawTargets == null || rawTargets.isEmpty()) {
            return Set.of(TARGET_SYSTEM_PROMPT, TARGET_KNOWLEDGE_NOTES, TARGET_QUICK_PROMPTS);
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String item : rawTargets) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String normalized = item.trim().toUpperCase(Locale.ROOT);
            if (!VALID_TARGETS.contains(normalized)) {
                throw AppException.badRequest("INVALID_PROMPT_TARGET", "不支持的生成目标：" + item);
            }
            result.add(normalized);
        }
        if (result.isEmpty()) {
            return Set.of(TARGET_SYSTEM_PROMPT, TARGET_KNOWLEDGE_NOTES, TARGET_QUICK_PROMPTS);
        }
        return Set.copyOf(result);
    }

    private String normalizePreset(String rawPreset) {
        if (rawPreset == null || rawPreset.isBlank()) {
            return "BALANCED";
        }
        String normalized = rawPreset.trim().toUpperCase(Locale.ROOT);
        if (!VALID_PRESETS.contains(normalized)) {
            throw AppException.badRequest("INVALID_PROMPT_PRESET", "不支持的风格预设：" + rawPreset);
        }
        return normalized;
    }

    private String resolveOverviewContext(ProjectEntity project) {
        if (project == null) {
            return null;
        }
        String overview = project.overviewText();
        if ((overview == null || overview.isBlank()) && project.rootPath() != null && !project.rootPath().isBlank()) {
            try {
                Path root = Path.of(project.rootPath());
                if (Files.isDirectory(root)) {
                    overview = overviewGenerator.generate(root, null);
                }
            } catch (Exception ignored) {
            }
        }
        return truncate(overview, MAX_OVERVIEW_CONTEXT_CHARS);
    }

    private String buildSystemInstruction(Set<String> targets, String preset) {
        String presetGuide = switch (preset) {
            case "BUSINESS" -> "风格定位：面向业务分析、实施与产品人员。回答应先给明确结论与业务规则，再用通俗术语分点说明条件与边界，避免堆砌无必要的底层代码符号。";
            case "DEVELOPER" -> "风格定位：面向研发排障与架构评审。要求精准指出模块职责、入口链路、关键参数校验、状态流转与异常分支。";
            case "MIGRATION" -> "风格定位：面向多端对照或跨端/重构迁移。要求明确对比两端 API 差异、运行环境约束、等价替换清单与完整可复用改写模板。";
            default -> "风格定位：通用兼顾型。先给直接结论，再按业务流程与核心实现分点阐述，兼顾可读性与技术准确性。";
        };

        StringBuilder keys = new StringBuilder();
        if (targets.contains(TARGET_SYSTEM_PROMPT)) {
            keys.append("- \"systemPrompt\"（字符串，400~1500 字，最多 8000 字）：约束该工程问答的口径、术语风格、结构规范与边界提醒。\n");
        }
        if (targets.contains(TARGET_KNOWLEDGE_NOTES)) {
            keys.append("- \"knowledgeNotes\"（Markdown 字符串，600~2500 字，最多 16000 字）：梳理该工程的模块划分、核心概念与待补齐清单；严禁捏造未在上下文中出现的表名、接口名或类名，确实无法从概览确定的细节请标注 `[待补充]`。\n");
        }
        if (targets.contains(TARGET_QUICK_PROMPTS)) {
            keys.append("- \"quickPrompts\"（对象数组，4~6 项，最多 8 项）：每项包含 `\"title\"`（<=20字短标题，上限40字）与 `\"prompt\"`（点击卡片即发送的高价值完整提问）。\n");
        }

        return """
                你是企业级源码咨询平台的提示词架构师。请根据管理员提供的工程信息，生成高质量的工程级配置草稿。
                %s
                严格要求：
                1. 只输出一个合法的 JSON 对象（不要加解释说明，不要输出 Markdown 标题包裹 JSON）。
                2. JSON 仅包含本次请求的字段：
                %s3. 所有事实仅基于输入提供的工程名称、描述、技术栈/目录/README 概览与已有内容，绝不编造未提及的具体文件、表名或接口路径；不确定的内容用 `[待补充]` 占位。
                """.formatted(presetGuide, keys);
    }

    private String buildUserPrompt(
            String projectName,
            String projectDesc,
            String overview,
            Set<String> targets,
            String preset,
            GenerateProjectPromptsRequest req
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("工程名称：").append(projectName).append("\n");
        if (projectDesc != null && !projectDesc.isBlank()) {
            sb.append("工程描述：").append(projectDesc.trim()).append("\n");
        }
        sb.append("风格预设：").append(preset).append("\n");
        sb.append("需要生成的字段：").append(String.join(", ", targets)).append("\n");

        if (req.instruction() != null && !req.instruction().isBlank()) {
            sb.append("管理员补充要求：\n").append(req.instruction().trim()).append("\n");
        }

        boolean shouldRefine = Boolean.TRUE.equals(req.refineExisting())
                || (req.refineExisting() == null && hasAnyExistingContent(req));
        if (shouldRefine) {
            if (req.currentSystemPrompt() != null && !req.currentSystemPrompt().isBlank()) {
                sb.append("\n当前已有「工程全局 Prompt」（请在此基础上优化补全或按补充要求改写）：\n")
                        .append(truncate(req.currentSystemPrompt().trim(), 4000)).append("\n");
            }
            if (req.currentKnowledgeNotes() != null && !req.currentKnowledgeNotes().isBlank()) {
                sb.append("\n当前已有「工程补充知识」（请保留其中准确业务事实，补充结构并清理冗余）：\n")
                        .append(truncate(req.currentKnowledgeNotes().trim(), 6000)).append("\n");
            }
            if (req.currentQuickPrompts() != null && !req.currentQuickPrompts().isEmpty()) {
                sb.append("\n当前已有「快捷提问模板」：\n");
                for (QuickPromptItem item : req.currentQuickPrompts()) {
                    if (item != null && item.title() != null && !item.title().isBlank()) {
                        sb.append("- ").append(item.title().trim()).append("：")
                                .append(item.prompt() != null ? item.prompt().trim() : "").append("\n");
                    }
                }
            }
        }

        if (overview != null && !overview.isBlank()) {
            sb.append("\n工程源码概览（技术栈 / 子模块 / 目录结构 / README）：\n")
                    .append(overview).append("\n");
        } else {
            sb.append("\n注：当前尚未扫描出工程源码概览，请根据工程名称、描述和场景要求生成通用且可直接二次编辑的框架模板，并在需要具体模块/表名处标注 `[待补充]`。\n");
        }

        return sb.toString();
    }

    private boolean hasAnyExistingContent(GenerateProjectPromptsRequest req) {
        return (req.currentSystemPrompt() != null && !req.currentSystemPrompt().isBlank())
                || (req.currentKnowledgeNotes() != null && !req.currentKnowledgeNotes().isBlank())
                || (req.currentQuickPrompts() != null && !req.currentQuickPrompts().isEmpty());
    }

    ParsedDraft parseOutput(String rawText, Set<String> targets) {
        String cleaned = stripThinkTags(rawText);
        if (cleaned == null || cleaned.isBlank()) {
            throw new AppException(HttpStatus.BAD_GATEWAY, "PROMPT_GENERATION_PARSE_FAILED", "模型返回内容为空，请重试");
        }

        String jsonCandidate = extractJsonObject(cleaned);
        if (jsonCandidate != null) {
            try {
                JsonNode root = objectMapper.readTree(jsonCandidate);
                if (root != null && root.isObject()) {
                    String sysPrompt = targets.contains(TARGET_SYSTEM_PROMPT)
                            ? normalizeGeneratedText(readTextField(root, "systemPrompt"), MAX_SYSTEM_PROMPT_CHARS)
                            : null;
                    String knowledge = targets.contains(TARGET_KNOWLEDGE_NOTES)
                            ? normalizeGeneratedText(readTextField(root, "knowledgeNotes"), MAX_KNOWLEDGE_NOTES_CHARS)
                            : null;
                    List<QuickPromptItem> quickPrompts = targets.contains(TARGET_QUICK_PROMPTS)
                            ? parseQuickPrompts(root.get("quickPrompts"))
                            : null;

                    boolean hasAny = (sysPrompt != null && !sysPrompt.isBlank())
                            || (knowledge != null && !knowledge.isBlank())
                            || (quickPrompts != null && !quickPrompts.isEmpty());
                    if (hasAny) {
                        return new ParsedDraft(sysPrompt, knowledge, quickPrompts);
                    }
                }
            } catch (Exception ignored) {
                // Fall through to single-target fallback or explicit parse failure.
            }
        }

        if (targets.size() == 1) {
            if (targets.contains(TARGET_SYSTEM_PROMPT)) {
                return new ParsedDraft(truncate(cleaned.trim(), MAX_SYSTEM_PROMPT_CHARS), null, null);
            }
            if (targets.contains(TARGET_KNOWLEDGE_NOTES)) {
                return new ParsedDraft(null, truncate(cleaned.trim(), MAX_KNOWLEDGE_NOTES_CHARS), null);
            }
        }
        throw new AppException(
                HttpStatus.BAD_GATEWAY,
                "PROMPT_GENERATION_PARSE_FAILED",
                "模型未返回有效的结构化提示词，请重试或切换模型"
        );
    }

    private List<QuickPromptItem> parseQuickPrompts(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<QuickPromptItem> result = new ArrayList<>();
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String title = truncate(readTextField(item, "title"), MAX_QUICK_PROMPT_TITLE_CHARS);
            String prompt = truncate(readTextField(item, "prompt"), MAX_QUICK_PROMPT_BODY_CHARS);
            if (title != null && !title.isBlank() && prompt != null && !prompt.isBlank()) {
                result.add(new QuickPromptItem(title.trim(), prompt.trim()));
                if (result.size() >= MAX_QUICK_PROMPTS) {
                    break;
                }
            }
        }
        return List.copyOf(result);
    }

    private String readTextField(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isTextual() ? node.asText() : node.toString();
    }

    private String normalizeGeneratedText(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return truncate(raw.trim(), maxLen);
    }

    private static String stripThinkTags(String raw) {
        if (raw == null) {
            return null;
        }
        String withoutClosed = THINK_BLOCK.matcher(raw).replaceAll("");
        return OPEN_THINK_TAIL.matcher(withoutClosed).replaceAll("").trim();
    }

    private static String extractJsonObject(String text) {
        Matcher fenced = FENCED_JSON.matcher(text);
        if (fenced.find()) {
            return fenced.group(1);
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    private void recordLog(
            LlmConfigEntity config,
            UUID operatorUserId,
            UUID projectId,
            Integer promptTokens,
            Integer completionTokens,
            long latencyMs,
            String status,
            String error
    ) {
        callLogRepository.insert(new CallLogEntry(
                UUID.randomUUID(),
                "PROMPT_GEN",
                operatorUserId,
                projectId,
                null,
                config.id(),
                config.modelName(),
                config.protocol(),
                promptTokens,
                completionTokens,
                latencyMs,
                status,
                truncate(error, MAX_ERROR_LENGTH),
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    private String sanitizeError(Throwable ex, String plainApiKey) {
        String raw = extractReadableMessage(ex);
        String sanitized = SecretSanitizer.sanitize(raw, plainApiKey);
        if (sanitized == null || sanitized.isBlank()) {
            return "模型调用异常";
        }
        return truncate(sanitized, MAX_ERROR_LENGTH);
    }

    private String extractReadableMessage(Throwable ex) {
        Throwable cur = ex;
        String candidate = null;
        while (cur != null) {
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                candidate = cur.getMessage();
            }
            cur = cur.getCause();
        }
        return candidate != null ? candidate : ex.getClass().getSimpleName();
    }

    private static String nonBlankOrElse(String candidate, String fallback) {
        return candidate != null && !candidate.isBlank() ? candidate.trim() : fallback;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private record StreamOutcome(ChatResponse response, String streamedText) {
    }

    record ParsedDraft(String systemPrompt, String knowledgeNotes, List<QuickPromptItem> quickPrompts) {
    }
}
