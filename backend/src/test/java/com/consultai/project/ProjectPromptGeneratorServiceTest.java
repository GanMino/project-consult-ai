package com.consultai.project;

import com.consultai.common.AppException;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.llm.ChatModelFactory;
import com.consultai.llm.LlmConfigEntity;
import com.consultai.llm.LlmConfigService;
import com.consultai.logging.CallLogEntry;
import com.consultai.logging.CallLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectPromptGeneratorServiceTest {

    private static final String TEST_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectOverviewGenerator overviewGenerator;

    @Mock
    private LlmConfigService llmConfigService;

    @Mock
    private ChatModelFactory chatModelFactory;

    @Mock
    private CallLogRepository callLogRepository;

    private SecretCryptoService cryptoService;
    private ProjectPromptGeneratorService service;
    private LlmConfigEntity llmConfig;
    private UUID operatorId;

    @BeforeEach
    void setUp() {
        cryptoService = new SecretCryptoService(TEST_KEY);
        service = new ProjectPromptGeneratorService(
                projectRepository,
                overviewGenerator,
                llmConfigService,
                cryptoService,
                chatModelFactory,
                callLogRepository,
                new ObjectMapper()
        );
        operatorId = UUID.randomUUID();
        llmConfig = new LlmConfigEntity(
                UUID.randomUUID(),
                "DefaultLLM",
                "openai",
                "https://mock.local/v1",
                cryptoService.encrypt("sk-super-secret-value-999"),
                "gpt-4o",
                0.2,
                4096,
                true,
                true,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
    }

    @Test
    void parsesFencedJsonWithThinkBlockForExistingProjectAndLogsPromptGenCall() {
        UUID projectId = UUID.randomUUID();
        ProjectEntity project = new ProjectEntity(
                projectId,
                "HopeBP",
                "工程安全管理平台",
                "GIT",
                "https://git.local/hopebp.git",
                "main",
                false,
                "/tmp/nonexistent-repo",
                null,
                "READY",
                null,
                "READY",
                "## 技术栈识别\n- Java 21 / Spring Boot\n- Vue 3 + Vant",
                null,
                llmConfig.id(),
                null,
                ProjectEntity.CITATION_ADMIN_ONLY,
                null,
                OffsetDateTime.now(ZoneOffset.UTC),
                OffsetDateTime.now(ZoneOffset.UTC),
                null,
                Map.of()
        );
        when(projectRepository.findActiveById(projectId)).thenReturn(Optional.of(project));
        when(llmConfigService.resolveActiveConfigForProject(llmConfig.id())).thenReturn(llmConfig);

        StreamingChatModel model = mock(StreamingChatModel.class);
        when(chatModelFactory.createStreamingChatModel(eq(llmConfig), eq("sk-super-secret-value-999"), any()))
                .thenReturn(model);

        String rawModelOutput = """
                <think>
                Analyzing tech stack and directory structure...
                </think>
                ```json
                {
                  "systemPrompt": "先给业务结论，再分点说明校验条件。",
                  "knowledgeNotes": "## 核心模块\\n- 作业票模块 `[待补充表名]`",
                  "quickPrompts": [
                    {"title": "  作业票上报规则  ", "prompt": "  说明作业票上报的状态流转与校验条件  "},
                    {"title": "", "prompt": "invalid empty title"},
                    {"title": "PC 与 APP 对照", "prompt": "对比 PC 端和 APP 端脚本扩展点"}
                  ]
                }
                ```
                """;
        doAnswer(inv -> {
            StreamingChatResponseHandler handler = inv.getArgument(1);
            handler.onPartialResponse(rawModelOutput);
            handler.onCompleteResponse(ChatResponse.builder()
                    .aiMessage(AiMessage.from(rawModelOutput))
                    .tokenUsage(new TokenUsage(320, 180))
                    .build());
            return null;
        }).when(model).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        GenerateProjectPromptsResponse resp = service.generateForProject(
                projectId,
                new GenerateProjectPromptsRequest(
                        null,
                        List.of("SYSTEM_PROMPT", "KNOWLEDGE_NOTES", "QUICK_PROMPTS"),
                        "BUSINESS",
                        "尽量精简",
                        true,
                        "旧约束",
                        null,
                        null,
                        null,
                        null
                ),
                operatorId
        );

        assertThat(resp.systemPrompt()).isEqualTo("先给业务结论，再分点说明校验条件。");
        assertThat(resp.knowledgeNotes()).contains("核心模块");
        assertThat(resp.quickPrompts()).hasSize(2);
        assertThat(resp.quickPrompts().getFirst()).isEqualTo(new QuickPromptItem("作业票上报规则", "说明作业票上报的状态流转与校验条件"));
        assertThat(resp.modelName()).isEqualTo("gpt-4o");

        ArgumentCaptor<CallLogEntry> logCaptor = ArgumentCaptor.forClass(CallLogEntry.class);
        verify(callLogRepository).insert(logCaptor.capture());
        CallLogEntry entry = logCaptor.getValue();
        assertThat(entry.callType()).isEqualTo("PROMPT_GEN");
        assertThat(entry.status()).isEqualTo("SUCCESS");
        assertThat(entry.projectId()).isEqualTo(projectId);
        assertThat(entry.promptTokens()).isEqualTo(320);
        assertThat(entry.completionTokens()).isEqualTo(180);
    }

    @Test
    void fallsBackToPlainTextForSingleSystemPromptTargetInDraftMode() {
        when(llmConfigService.resolveActiveConfigForProject(null)).thenReturn(llmConfig);
        StreamingChatModel model = mock(StreamingChatModel.class);
        when(chatModelFactory.createStreamingChatModel(eq(llmConfig), eq("sk-super-secret-value-999"), any()))
                .thenReturn(model);

        doAnswer(inv -> {
            StreamingChatResponseHandler handler = inv.getArgument(1);
            String plain = "<think>thinking</think>先给结论，再列出核心参数校验与异常处理。";
            handler.onPartialResponse(plain);
            handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(plain)).build());
            return null;
        }).when(model).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        GenerateProjectPromptsResponse resp = service.generateForDraft(
                new GenerateProjectPromptsRequest(
                        null,
                        List.of("SYSTEM_PROMPT"),
                        "DEVELOPER",
                        null,
                        false,
                        null,
                        null,
                        null,
                        "OrderAPI",
                        "订单微服务"
                ),
                operatorId
        );

        assertThat(resp.systemPrompt()).isEqualTo("先给结论，再列出核心参数校验与异常处理。");
        assertThat(resp.knowledgeNotes()).isNull();
        assertThat(resp.quickPrompts()).isNull();
    }

    @Test
    void validatesDraftNamePresetTargetAndSanitizesFailedCallLogs() {
        assertThatThrownBy(() -> service.generateForDraft(
                new GenerateProjectPromptsRequest(null, null, null, null, null, null, null, null, "  ", null),
                operatorId
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_PROJECT_NAME");

        assertThatThrownBy(() -> service.generateForDraft(
                new GenerateProjectPromptsRequest(null, List.of("UNKNOWN"), null, null, null, null, null, null, "Demo", null),
                operatorId
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_PROMPT_TARGET");

        assertThatThrownBy(() -> service.generateForDraft(
                new GenerateProjectPromptsRequest(null, List.of("SYSTEM_PROMPT"), "INVALID", null, null, null, null, null, "Demo", null),
                operatorId
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_PROMPT_PRESET");

        when(llmConfigService.resolveActiveConfigForProject(null)).thenReturn(llmConfig);
        StreamingChatModel failingModel = mock(StreamingChatModel.class);
        when(chatModelFactory.createStreamingChatModel(eq(llmConfig), eq("sk-super-secret-value-999"), any()))
                .thenReturn(failingModel);
        doAnswer(inv -> {
            StreamingChatResponseHandler handler = inv.getArgument(1);
            handler.onError(new RuntimeException("Auth failed with token sk-super-secret-value-999"));
            return null;
        }).when(failingModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        assertThatThrownBy(() -> service.generateForDraft(
                new GenerateProjectPromptsRequest(null, List.of("SYSTEM_PROMPT"), "BALANCED", null, null, null, null, null, "Demo", null),
                operatorId
        )).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("PROMPT_GENERATION_FAILED");

        ArgumentCaptor<CallLogEntry> logCaptor = ArgumentCaptor.forClass(CallLogEntry.class);
        verify(callLogRepository).insert(logCaptor.capture());
        assertThat(logCaptor.getValue().callType()).isEqualTo("PROMPT_GEN");
        assertThat(logCaptor.getValue().status()).isEqualTo("FAILED");
        assertThat(logCaptor.getValue().error()).doesNotContain("sk-super-secret-value-999");
    }
}
