package com.consultai.llm;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.anthropic.AnthropicStreamingChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiStreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ChatModelFactoryTest {

    private final ChatModelFactory factory = new ChatModelFactory();

    @Test
    void createsChatAndStreamingModelsForAllThreeProtocols() {
        LlmConfigEntity openai = config("openai", "https://api.openai.com/v1", "gpt-4o");
        LlmConfigEntity anthropic = config("anthropic", null, "claude-sonnet-4");
        LlmConfigEntity gemini = config("gemini", null, "gemini-2.5-flash");

        ChatModel openaiChat = factory.createChatModel(openai, "sk-openai", Duration.ofSeconds(15), 16);
        StreamingChatModel openaiStream = factory.createStreamingChatModel(openai, "sk-openai", Duration.ofSeconds(30));
        assertThat(openaiChat).isInstanceOf(OpenAiChatModel.class);
        assertThat(openaiStream).isInstanceOf(OpenAiStreamingChatModel.class);

        ChatModel anthropicChat = factory.createChatModel(anthropic, "sk-ant", Duration.ofSeconds(15), 16);
        StreamingChatModel anthropicStream = factory.createStreamingChatModel(anthropic, "sk-ant", Duration.ofSeconds(30));
        assertThat(anthropicChat).isInstanceOf(AnthropicChatModel.class);
        assertThat(anthropicStream).isInstanceOf(AnthropicStreamingChatModel.class);

        ChatModel geminiChat = factory.createChatModel(gemini, "AIza-gemini", Duration.ofSeconds(15), 16);
        StreamingChatModel geminiStream = factory.createStreamingChatModel(gemini, "AIza-gemini", Duration.ofSeconds(30));
        assertThat(geminiChat).isInstanceOf(GoogleAiGeminiChatModel.class);
        assertThat(geminiStream).isInstanceOf(GoogleAiGeminiStreamingChatModel.class);
    }

    @Test
    void usesSolCompletionLimitForProbeAndStreaming() {
        var sol = config("openai", "https://api.openai.com/v1", "gpt-6.2-sol");
        var probe = (OpenAiChatModel) factory.createChatModel(sol, "test", Duration.ofSeconds(5), 16);
        var stream = (OpenAiStreamingChatModel) factory.createStreamingChatModel(sol, "test", Duration.ofSeconds(5));
        assertThat(probe.defaultRequestParameters().maxCompletionTokens()).isEqualTo(16);
        assertThat(stream.defaultRequestParameters().maxCompletionTokens()).isEqualTo(1024);
        assertThat(probe.defaultRequestParameters().temperature()).isNull();
        assertThat(stream.defaultRequestParameters().temperature()).isNull();
        assertThat(probe.defaultRequestParameters().maxOutputTokens()).isNull();
        assertThat(stream.defaultRequestParameters().maxOutputTokens()).isNull();

        var legacy = config("openai", "https://example.org/v1", "gateway-model");
        var model = (OpenAiChatModel) factory.createChatModel(legacy, "test", Duration.ofSeconds(5), 256);
        assertThat(model.defaultRequestParameters().temperature()).isEqualTo(0.2);
        assertThat(model.defaultRequestParameters().maxOutputTokens()).isEqualTo(256);
        assertThat(model.defaultRequestParameters().maxCompletionTokens()).isNull();
    }

    private LlmConfigEntity config(String protocol, String baseUrl, String modelName) {
        return new LlmConfigEntity(
                UUID.randomUUID(),
                protocol + "-cfg",
                protocol,
                baseUrl,
                new byte[]{1, 2, 3},
                modelName,
                0.2,
                1024,
                false,
                true,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
    }
}
