package com.consultai.llm;

import com.consultai.crypto.SecretCryptoService;
import com.consultai.crypto.SecretSanitizer;
import com.consultai.logging.CallLogEntry;
import com.consultai.logging.CallLogRepository;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Executes a minimal real LLM connectivity probe and logs the outcome as a {@code TEST} call.
 */
@Service
public class LlmConnectivityService {

    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(20);
    private static final int TEST_MAX_TOKENS = 16;
    private static final int MAX_ERROR_LENGTH = 500;

    private final LlmConfigService llmConfigService;
    private final SecretCryptoService cryptoService;
    private final ChatModelFactory chatModelFactory;
    private final CallLogRepository callLogRepository;

    public LlmConnectivityService(
            LlmConfigService llmConfigService,
            SecretCryptoService cryptoService,
            ChatModelFactory chatModelFactory,
            CallLogRepository callLogRepository
    ) {
        this.llmConfigService = llmConfigService;
        this.cryptoService = cryptoService;
        this.chatModelFactory = chatModelFactory;
        this.callLogRepository = callLogRepository;
    }

    public ConnectivityTestResult testConnectivity(UUID configId, UUID operatorUserId) {
        LlmConfigEntity config = llmConfigService.requireEntity(configId);
        String plainApiKey = cryptoService.decrypt(config.apiKeyEnc());
        long startNanos = System.nanoTime();

        try {
            ChatModel model = chatModelFactory.createChatModel(config, plainApiKey, TEST_TIMEOUT, TEST_MAX_TOKENS);
            ChatResponse response = model.chat(
                    ChatRequest.builder()
                            .messages(UserMessage.from("Reply with OK"))
                            .build()
            );
            long latencyMs = elapsedMs(startNanos);
            TokenUsage usage = response != null ? response.tokenUsage() : null;
            Integer promptTokens = usage != null ? usage.inputTokenCount() : null;
            Integer completionTokens = usage != null ? usage.outputTokenCount() : null;

            recordLog(config, operatorUserId, promptTokens, completionTokens, latencyMs, "SUCCESS", null);
            return new ConnectivityTestResult(true, latencyMs, "连接成功");
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String sanitized = sanitizeError(ex, plainApiKey);
            recordLog(config, operatorUserId, null, null, latencyMs, "FAILED", sanitized);
            return new ConnectivityTestResult(false, latencyMs, sanitized);
        }
    }

    public ConnectivityTestResult testVision(UUID configId, UUID operatorId) {
        LlmConfigEntity config = llmConfigService.requireEntity(configId);
        String apiKey = cryptoService.decrypt(config.apiKeyEnc());
        long start = System.nanoTime();
        ChatResponse response;
        VisionChallenge challenge;
        try {
            challenge = VisionChallenge.create();
            ChatModel model = chatModelFactory.createChatModel(config, apiKey, TEST_TIMEOUT, 256);
            response = model.chat(ChatRequest.builder().messages(challenge.message()).build());
        } catch (Exception ex) {
            String reason = sanitizeError(ex, apiKey);
            long ms = elapsedMs(start);
            String lower = reason.toLowerCase(java.util.Locale.ROOT);
            if ((lower.contains("image") || lower.contains("vision")) &&
                    (lower.contains("unsupported") || lower.contains("not support") || lower.contains("not supported"))) {
                llmConfigService.recordVision(config, "FAILED");
            }
            recordLog(config, operatorId, null, null, ms, "FAILED", reason);
            return new ConnectivityTestResult(false, ms, reason);
        }
        boolean passed = response != null && response.aiMessage() != null && challenge.matches(response.aiMessage().text());
        llmConfigService.recordVision(config, passed ? "PASSED" : "FAILED");
        String summary = passed ? "正确识别了测试图中的颜色顺序" : "返回内容与测试图不一致";
        long ms = elapsedMs(start);
        TokenUsage usage = response == null ? null : response.tokenUsage();
        recordLog(config, operatorId, usage == null ? null : usage.inputTokenCount(),
                usage == null ? null : usage.outputTokenCount(), ms, passed ? "SUCCESS" : "FAILED", passed ? null : summary);
        return new ConnectivityTestResult(passed, ms, summary);
    }

    private void recordLog(
            LlmConfigEntity config,
            UUID operatorUserId,
            Integer promptTokens,
            Integer completionTokens,
            long latencyMs,
            String status,
            String error
    ) {
        callLogRepository.insert(new CallLogEntry(
                UUID.randomUUID(),
                "TEST",
                operatorUserId,
                null,
                null,
                config.id(),
                config.modelName(),
                config.protocol(),
                promptTokens,
                completionTokens,
                latencyMs,
                status,
                error,
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    private long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private String sanitizeError(Throwable ex, String plainApiKey) {
        String rawMessage = extractReadableMessage(ex);
        String sanitized = SecretSanitizer.sanitize(rawMessage, plainApiKey);
        if (sanitized == null || sanitized.isBlank()) {
            return "连接失败";
        }
        if (sanitized.length() > MAX_ERROR_LENGTH) {
            return sanitized.substring(0, MAX_ERROR_LENGTH);
        }
        return sanitized;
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
}
