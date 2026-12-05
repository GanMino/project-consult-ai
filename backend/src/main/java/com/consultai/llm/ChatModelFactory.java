package com.consultai.llm;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.anthropic.AnthropicStreamingChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiStreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class ChatModelFactory {

    public ChatModel createChatModel(
            LlmConfigEntity config,
            String plainApiKey,
            Duration timeout,
            Integer maxTokensOverride
    ) {
        LlmProtocol protocol = LlmProtocol.fromValue(config.protocol())
                .orElseThrow(() -> new IllegalArgumentException("Unsupported protocol: " + config.protocol()));
        Integer effectiveMaxTokens = maxTokensOverride != null ? maxTokensOverride : config.maxTokens();

        return switch (protocol) {
            case OPENAI -> buildOpenAiChat(config, plainApiKey, timeout, effectiveMaxTokens);
            case ANTHROPIC -> buildAnthropicChat(config, plainApiKey, timeout, effectiveMaxTokens);
            case GEMINI -> buildGeminiChat(config, plainApiKey, timeout, effectiveMaxTokens);
        };
    }

    public static java.util.List<String> reasoningLevels(LlmConfigEntity config) {
        return LlmProtocol.fromValue(config.protocol()).orElse(null) == LlmProtocol.OPENAI
                && "gpt-6.2-sol".equals(config.modelName())
                ? java.util.List.of("low", "medium", "high", "xhigh") : java.util.List.of();
    }

    public StreamingChatModel createStreamingChatModel(
            LlmConfigEntity config,
            String plainApiKey,
            Duration timeout
    ) {
        return createStreamingChatModel(config, plainApiKey, timeout, null);
    }

    public StreamingChatModel createStreamingChatModel(LlmConfigEntity config, String plainApiKey,
            Duration timeout, String effort) {
        LlmProtocol protocol = LlmProtocol.fromValue(config.protocol())
                .orElseThrow(() -> new IllegalArgumentException("Unsupported protocol: " + config.protocol()));

        return switch (protocol) {
            case OPENAI -> "gpt-6.2-sol".equals(config.modelName())
                    ? new SolResponsesModel(config, plainApiKey, timeout, effort)
                    : buildOpenAiStreaming(config, plainApiKey, timeout);
            case ANTHROPIC -> buildAnthropicStreaming(config, plainApiKey, timeout);
            case GEMINI -> buildGeminiStreaming(config, plainApiKey, timeout);
        };
    }

    private ChatModel buildOpenAiChat(
            LlmConfigEntity cfg, String apiKey, Duration timeout, Integer maxTokens
    ) {
        var b = OpenAiChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(cfg.baseUrl())
                .modelName(cfg.modelName())
                .timeout(timeout);
        b.defaultRequestParameters(openAiParameters(cfg, maxTokens));
        return b.build();
    }

    private OpenAiChatRequestParameters openAiParameters(LlmConfigEntity cfg, Integer limit) {
        var parameters = OpenAiChatRequestParameters.builder();
        if ("gpt-6.2-sol".equals(cfg.modelName())) {
            if (limit != null) {
                parameters.maxCompletionTokens(limit);
            }
        } else {
            if (limit != null) {
                parameters.maxOutputTokens(limit);
            }
            if (cfg.temperature() != null) {
                parameters.temperature(cfg.temperature());
            }
        }
        return parameters.build();
    }

    private ChatModel buildAnthropicChat(
            LlmConfigEntity cfg, String apiKey, Duration timeout, Integer maxTokens
    ) {
        var b = AnthropicChatModel.builder()
                .apiKey(apiKey)
                .modelName(cfg.modelName())
                .timeout(timeout);
        if (cfg.baseUrl() != null && !cfg.baseUrl().isBlank()) {
            b.baseUrl(cfg.baseUrl());
        }
        if (cfg.temperature() != null) {
            b.temperature(cfg.temperature());
        }
        if (maxTokens != null) {
            b.maxTokens(maxTokens);
        }
        return b.build();
    }

    private ChatModel buildGeminiChat(
            LlmConfigEntity cfg, String apiKey, Duration timeout, Integer maxTokens
    ) {
        var b = GoogleAiGeminiChatModel.builder()
                .apiKey(apiKey)
                .modelName(cfg.modelName())
                .timeout(timeout);
        if (cfg.temperature() != null) {
            b.temperature(cfg.temperature());
        }
        if (maxTokens != null) {
            b.maxOutputTokens(maxTokens);
        }
        return b.build();
    }

    private StreamingChatModel buildOpenAiStreaming(LlmConfigEntity cfg, String apiKey, Duration timeout) {
        var b = OpenAiStreamingChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(cfg.baseUrl())
                .modelName(cfg.modelName())
                .timeout(timeout);
        b.defaultRequestParameters(openAiParameters(cfg, cfg.maxTokens()));
        return b.build();
    }

    private StreamingChatModel buildAnthropicStreaming(LlmConfigEntity cfg, String apiKey, Duration timeout) {
        var b = AnthropicStreamingChatModel.builder()
                .apiKey(apiKey)
                .modelName(cfg.modelName())
                .timeout(timeout);
        if (cfg.baseUrl() != null && !cfg.baseUrl().isBlank()) {
            b.baseUrl(cfg.baseUrl());
        }
        if (cfg.temperature() != null) {
            b.temperature(cfg.temperature());
        }
        if (cfg.maxTokens() != null) {
            b.maxTokens(cfg.maxTokens());
        }
        return b.build();
    }

    private StreamingChatModel buildGeminiStreaming(LlmConfigEntity cfg, String apiKey, Duration timeout) {
        var b = GoogleAiGeminiStreamingChatModel.builder()
                .apiKey(apiKey)
                .modelName(cfg.modelName())
                .timeout(timeout);
        if (cfg.temperature() != null) {
            b.temperature(cfg.temperature());
        }
        if (cfg.maxTokens() != null) {
            b.maxOutputTokens(cfg.maxTokens());
        }
        return b.build();
    }
}
