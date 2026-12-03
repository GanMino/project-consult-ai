package com.consultai.llm;

import com.consultai.crypto.SecretCryptoService;
import com.consultai.logging.CallLogEntry;
import com.consultai.logging.CallLogRepository;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LlmConnectivityServiceTest {

    private static final String TEST_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Mock
    private LlmConfigService llmConfigService;

    @Mock
    private ChatModelFactory chatModelFactory;

    @Mock
    private CallLogRepository callLogRepository;

    @Mock
    private ChatModel chatModel;

    private SecretCryptoService cryptoService;
    private LlmConnectivityService service;

    @BeforeEach
    void setUp() {
        cryptoService = new SecretCryptoService(TEST_KEY);
        service = new LlmConnectivityService(llmConfigService, cryptoService, chatModelFactory, callLogRepository);
    }

    @Test
    void recordsSuccessfulTestCallLogWithTokenUsage() {
        UUID configId = UUID.randomUUID();
        UUID operatorId = UUID.randomUUID();
        String plainKey = "sk-live-success-9999";
        LlmConfigEntity entity = new LlmConfigEntity(
                configId,
                "Prod OpenAI",
                "openai",
                "https://api.openai.com/v1",
                cryptoService.encrypt(plainKey),
                "gpt-4o",
                0.2,
                2048,
                true,
                true,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(llmConfigService.requireEntity(configId)).thenReturn(entity);
        when(chatModelFactory.createChatModel(eq(entity), eq(plainKey), any(Duration.class), eq(16)))
                .thenReturn(chatModel);
        ChatResponse response = ChatResponse.builder()
                .aiMessage(AiMessage.from("OK"))
                .tokenUsage(new TokenUsage(5, 2))
                .build();
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(response);

        ConnectivityTestResult result = service.testConnectivity(configId, operatorId);

        assertThat(result.success()).isTrue();
        assertThat(result.latencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(result.message()).isEqualTo("连接成功");

        ArgumentCaptor<CallLogEntry> captor = ArgumentCaptor.forClass(CallLogEntry.class);
        verify(callLogRepository).insert(captor.capture());
        CallLogEntry logEntry = captor.getValue();
        assertThat(logEntry.callType()).isEqualTo("TEST");
        assertThat(logEntry.status()).isEqualTo("SUCCESS");
        assertThat(logEntry.userId()).isEqualTo(operatorId);
        assertThat(logEntry.projectId()).isNull();
        assertThat(logEntry.conversationId()).isNull();
        assertThat(logEntry.configId()).isEqualTo(configId);
        assertThat(logEntry.promptTokens()).isEqualTo(5);
        assertThat(logEntry.completionTokens()).isEqualTo(2);
        assertThat(logEntry.error()).isNull();
    }

    @Test
    void recordsFailedTestCallLogWithSanitizedErrorAndNoPlaintextLeak() {
        UUID configId = UUID.randomUUID();
        UUID operatorId = UUID.randomUUID();
        String plainKey = "sk-secret-do-not-leak-8888";
        LlmConfigEntity entity = new LlmConfigEntity(
                configId,
                "Bad Gemini",
                "gemini",
                null,
                cryptoService.encrypt(plainKey),
                "gemini-2.5-flash",
                0.2,
                2048,
                false,
                true,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(llmConfigService.requireEntity(configId)).thenReturn(entity);
        when(chatModelFactory.createChatModel(eq(entity), eq(plainKey), any(Duration.class), eq(16)))
                .thenReturn(chatModel);
        when(chatModel.chat(any(ChatRequest.class)))
                .thenThrow(new RuntimeException(
                        "401 Unauthorized calling ?key=" + plainKey + " with Bearer " + plainKey
                ));

        ConnectivityTestResult result = service.testConnectivity(configId, operatorId);

        assertThat(result.success()).isFalse();
        assertThat(result.message()).doesNotContain(plainKey);
        assertThat(result.message()).contains("[REDACTED]");

        ArgumentCaptor<CallLogEntry> captor = ArgumentCaptor.forClass(CallLogEntry.class);
        verify(callLogRepository).insert(captor.capture());
        CallLogEntry logEntry = captor.getValue();
        assertThat(logEntry.callType()).isEqualTo("TEST");
        assertThat(logEntry.status()).isEqualTo("FAILED");
        assertThat(logEntry.error()).doesNotContain(plainKey);
        assertThat(logEntry.error()).contains("[REDACTED]");
    }
}
