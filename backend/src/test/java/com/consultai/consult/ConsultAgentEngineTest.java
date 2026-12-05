package com.consultai.consult;

import com.consultai.config.AppProperties;
import com.consultai.llm.LlmConfigEntity;
import com.consultai.logging.CallLogEntry;
import com.consultai.logging.CallLogRepository;
import com.consultai.project.ProjectPathSandbox;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ConsultAgentEngineTest {

    @Mock
    private CallLogRepository callLogRepository;

    @TempDir
    Path projectRoot;

    private CodeToolExecutor toolExecutor;
    private ConversationContextPruner pruner;
    private ConsultAgentEngine.AskContext askCtx;

    @BeforeEach
    void setUp() throws Exception {
        toolExecutor = new CodeToolExecutor(new ProjectPathSandbox(), new ObjectMapper());
        pruner = new ConversationContextPruner();

        Files.createDirectories(projectRoot.resolve("src"));
        Files.writeString(projectRoot.resolve("src/Main.java"), "public class Main {\n  public static void main(String[] args) {}\n}\n");

        LlmConfigEntity cfg = new LlmConfigEntity(
                UUID.randomUUID(), "TestOpenAI", "openai", "https://mock.local/v1",
                new byte[]{1, 2, 3}, "gpt-4o", 0.2, 1024, true, true, OffsetDateTime.now(ZoneOffset.UTC)
        );
        askCtx = new ConsultAgentEngine.AskContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cfg, "sk-test", false, null, null, null);
    }

    @Test
    void scopesReadsAndCitationsToSelectedProjectsWithinOneRound() throws Exception {
        Path second = Files.createTempDirectory(projectRoot, "consumer");
        Files.createDirectories(second.resolve("src"));
        Files.writeString(second.resolve("src/Main.java"), "sender.consume(APPROVAL_EVENT);");
        var producer = new ConsultAgentEngine.ToolProject(askCtx.projectId(), "审批系统", projectRoot);
        var consumer = new ConsultAgentEngine.ToolProject(UUID.randomUUID(), "消息中心", second);
        var ctx = new ConsultAgentEngine.AskContext(askCtx.userId(), producer.id(), askCtx.conversationId(),
                askCtx.config(), "", false, null, null, 1, List.of(producer, consumer));
        var engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository, new ObjectMapper(), new AppProperties());
        var requests = new ArrayList<ChatRequest>();
        StreamingChatModel model = new StreamingChatModel() {
            @Override public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                requests.add(request);
                if (requests.size() == 1) {
                    var reads = List.of("read_file_p1", "read_file_p2", "read_file_p3").stream().map(tool ->
                            ToolExecutionRequest.builder().id(tool).name(tool)
                                    .arguments("{\"path\":\"src/Main.java\"}").build()).toList();
                    handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(reads)).build());
                } else {
                    handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("已核对")).build());
                }
            }
        };
        var result = engine.run(model, projectRoot, producer.name(), null, List.of(), "追踪消息", ctx,
                new AtomicBoolean(), new ConsultAgentEngine.AgentEventListener() {
                    public void onToolEvent(ToolTraceItem item) {}
                    public void onDelta(String text) {}
                });
        assertThat(requests).hasSize(2);
        assertThat(requests.getFirst().toolSpecifications()).hasSize(10);
        assertThat(requests.getLast().toolSpecifications()).isNullOrEmpty();
        assertThat(requests.getLast().messages().toString()).contains("public class Main", "sender.consume", "工具执行失败");
        assertThat(result.citations()).extracting(FileCitation::projectId).containsExactly(producer.id(), consumer.id());
        assertThat(result.citations()).extracting(FileCitation::path).containsOnly("src/Main.java");
    }

    @Test
    void lengthLimitedAnswerContinuesWithoutDuplicatingPrefixOrStartingAnotherToolLoop() {
        var engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository, new ObjectMapper(), new AppProperties());
        List<ChatRequest> requests = new ArrayList<>();
        StreamingChatModel model = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                boolean first = requests.isEmpty();
                requests.add(request);
                handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(first ? "var x =" : " 1;"))
                        .finishReason(first ? dev.langchain4j.model.output.FinishReason.LENGTH : dev.langchain4j.model.output.FinishReason.STOP)
                        .build());
            }
        };
        var visible = new StringBuilder();
        var rounds = new ArrayList<Integer>();
        var listener = new ConsultAgentEngine.AgentEventListener() {
            @Override public void onProgress(int round, int limit) { rounds.add(round); }
            @Override public void onToolEvent(ToolTraceItem unused) {}
            @Override public void onDelta(String delta) { visible.append(delta); }
        };
        var first = engine.run(model, projectRoot, "demo", null, List.of(), "写代码", askCtx, new AtomicBoolean(), listener);
        assertThat(first.finishReason()).isEqualTo("LENGTH");
        var original = new MessageEntity(UUID.randomUUID(), askCtx.conversationId(), "assistant", first.answerText(),
                first.toolTrace(), first.citations(), first.finishReason(), null, OffsetDateTime.now(), List.of());
        var next = engine.continueAnswer(model, "demo", null, true, List.of(original), original, askCtx, new AtomicBoolean(), listener);
        assertThat(next.finishReason()).isEqualTo("STOP");
        assertThat(next.answerText()).isEqualTo("var x = 1;");
        assertThat(visible.toString()).isEqualTo(next.answerText());
        assertThat(requests.getLast().toolSpecifications()).isNullOrEmpty();
        assertThat(requests.getLast().messages().toString()).contains("var x =");
        assertThat(rounds).containsExactly(1);
    }

    @Test
    void deepThinkingUsesASeparatePlanningTurnAndOnlyStreamsTheAnswer() {
        ConsultAgentEngine engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository,
                new ObjectMapper(), new AppProperties());
        var context = new ConsultAgentEngine.AskContext(askCtx.userId(), askCtx.projectId(),
                askCtx.conversationId(), askCtx.config(), askCtx.plainApiKey(), true, null, null, null);
        List<ChatRequest> requests = new ArrayList<>();
        StreamingChatModel model = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                requests.add(request);
                String text = requests.size() == 1 ? "核对移动端表单入口" : "已确认入口";
                handler.onPartialResponse(text);
                handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(text)).build());
            }
        };
        StringBuilder visible = new StringBuilder();
        var result = engine.run(model, projectRoot, "demo", "", List.of(), "入口在哪里？", context,
                new AtomicBoolean(), new ConsultAgentEngine.AgentEventListener() {
                    public void onToolEvent(ToolTraceItem item) {}
                    public void onDelta(String text) { visible.append(text); }
                });
        assertThat(requests).hasSize(2);
        assertThat(requests.getFirst().toolSpecifications()).isNullOrEmpty();
        assertThat(requests.getLast().messages().toString()).contains("核对移动端表单入口");
        assertThat(result.answerText()).isEqualTo("已确认入口");
        assertThat(visible.toString()).isEqualTo(result.answerText());
    }

    @Test
    void runsToolCallsCollectsReadFileOnlyCitationsAndLogsWithoutUsageNpe() {
        AppProperties props = new AppProperties();
        props.setAgentMaxIterations(5);
        ConsultAgentEngine engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository, new ObjectMapper(), props);

        AtomicInteger turn = new AtomicInteger(0);
        StreamingChatModel mockModel = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                int t = turn.incrementAndGet();
                if (t == 1) {
                    ToolExecutionRequest listReq = ToolExecutionRequest.builder()
                            .id("call-1").name("list_dir").arguments("{\"path\":\".\",\"depth\":2}")
                            .build();
                    ToolExecutionRequest readReq = ToolExecutionRequest.builder()
                            .id("call-2").name("read_file").arguments("{\"path\":\"src/Main.java\",\"startLine\":1,\"endLine\":2}")
                            .build();
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from(List.of(listReq, readReq)))
                            .tokenUsage(null)
                            .build());
                } else {
                    handler.onPartialResponse("入口在 ");
                    handler.onPartialResponse("`src/Main.java`");
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from("入口在 `src/Main.java`"))
                            .tokenUsage(null)
                            .build());
                }
            }
        };

        List<ToolTraceItem> toolEvents = new ArrayList<>();
        StringBuilder deltas = new StringBuilder();
        ConsultAgentEngine.AgentRunResult result = engine.run(
                mockModel, projectRoot, "demo", "overview", List.of(), "入口在哪里？",
                askCtx, new AtomicBoolean(false),
                new ConsultAgentEngine.AgentEventListener() {
                    @Override
                    public void onToolEvent(ToolTraceItem item) {
                        toolEvents.add(item);
                    }

                    @Override
                    public void onDelta(String text) {
                        deltas.append(text);
                    }
                }
        );

        assertThat(result.cancelled()).isFalse();
        assertThat(result.answerText()).isEqualTo("入口在 `src/Main.java`");
        assertThat(deltas.toString()).isEqualTo("入口在 `src/Main.java`");
        assertThat(result.citations()).containsExactly(new FileCitation("src/Main.java", 1, 2));
        assertThat(toolEvents).hasSize(4); // running + done for 2 tools

        ArgumentCaptor<CallLogEntry> logCaptor = ArgumentCaptor.forClass(CallLogEntry.class);
        verify(callLogRepository, times(2)).insert(logCaptor.capture());
        assertThat(logCaptor.getAllValues()).allSatisfy(entry -> {
            assertThat(entry.callType()).isEqualTo("ASK");
            assertThat(entry.status()).isEqualTo("SUCCESS");
            assertThat(entry.promptTokens()).isNull();
            assertThat(entry.completionTokens()).isNull();
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(ints = {3})
    void forcesToolFreeFinalResponseWhenIterationCapReached(Integer projectLimit) {
        AppProperties props = new AppProperties();
        props.setAgentMaxIterations(2);
        ConsultAgentEngine engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository, new ObjectMapper(), props);

        List<Integer> toolSpecCountsPerTurn = new ArrayList<>();
        StreamingChatModel endlessToolModel = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                int specCount = request.toolSpecifications() != null ? request.toolSpecifications().size() : 0;
                toolSpecCountsPerTurn.add(specCount);
                if (specCount > 0) {
                    ToolExecutionRequest listReq = ToolExecutionRequest.builder()
                            .id("call-" + toolSpecCountsPerTurn.size())
                            .name("list_dir")
                            .arguments("{\"path\":\".\"}")
                            .build();
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from(List.of(listReq)))
                            .build());
                } else {
                    handler.onPartialResponse("已达轮次上限，结论如下。");
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from("已达轮次上限，结论如下。"))
                            .build());
                }
            }
        };

        ConsultAgentEngine.AgentRunResult result = engine.run(
                endlessToolModel, projectRoot, "demo", null, List.of(), "总结架构",
                new ConsultAgentEngine.AskContext(askCtx.userId(), askCtx.projectId(), askCtx.conversationId(),
                        askCtx.config(), askCtx.plainApiKey(), false, null, null, projectLimit), new AtomicBoolean(false),
                new ConsultAgentEngine.AgentEventListener() {
                    @Override
                    public void onToolEvent(ToolTraceItem item) {}

                    @Override
                    public void onDelta(String text) {}
                }
        );

        assertThat(toolSpecCountsPerTurn).containsExactlyElementsOf(projectLimit == null ? List.of(5, 5, 0) : List.of(5, 5, 5, 0));
        assertThat(result.answerText()).contains("已达轮次上限");
    }

    @Test
    void movesIntermediateToolTurnProseIntoThoughtTraceAndTriggersClearDraft() {
        AppProperties props = new AppProperties();
        props.setAgentMaxIterations(5);
        ConsultAgentEngine engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository, new ObjectMapper(), props);

        AtomicInteger turn = new AtomicInteger(0);
        StreamingChatModel proseThenToolModel = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                int t = turn.incrementAndGet();
                if (t == 1) {
                    handler.onPartialResponse("我先查看入口文件再分析。");
                    ToolExecutionRequest readReq = ToolExecutionRequest.builder()
                            .id("call-1")
                            .name("read_file")
                            .arguments("{\"path\":\"src/Main.java\",\"startLine\":1,\"endLine\":2}")
                            .build();
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from("我先查看入口文件再分析。", List.of(readReq)))
                            .build());
                } else {
                    handler.onPartialResponse("最终结论：程序入口位于 Main。");
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from("最终结论：程序入口位于 Main。"))
                            .build());
                }
            }
        };

        List<ToolTraceItem> clearedThoughts = new ArrayList<>();
        StringBuilder uiDraft = new StringBuilder();
        ConsultAgentEngine.AgentRunResult result = engine.run(
                proseThenToolModel, projectRoot, "demo", "overview", "仅输出结论", true,
                List.of(), "入口在哪里？", askCtx, new AtomicBoolean(false),
                new ConsultAgentEngine.AgentEventListener() {
                    @Override
                    public void onToolEvent(ToolTraceItem item) {}

                    @Override
                    public void onClearDraft(ToolTraceItem thoughtStep) {
                        clearedThoughts.add(thoughtStep);
                        uiDraft.setLength(0);
                    }

                    @Override
                    public void onDelta(String text) {
                        uiDraft.append(text);
                    }
                }
        );

        assertThat(clearedThoughts).hasSize(1);
        assertThat(clearedThoughts.getFirst().tool()).isEqualTo("thought");
        assertThat(clearedThoughts.getFirst().resultSummary()).contains("我先查看入口文件再分析");
        assertThat(uiDraft.toString()).isEqualTo("最终结论：程序入口位于 Main。");
        assertThat(result.answerText()).isEqualTo("最终结论：程序入口位于 Main。");
        assertThat(result.toolTrace()).extracting(ToolTraceItem::tool).contains("thought", "read_file");
    }

    @Test
    void deduplicatesIdenticalToolCallsAndSupportsFindFilesAndGitLog() {
        AppProperties props = new AppProperties();
        props.setAgentMaxIterations(5);
        ConsultAgentEngine engine = new ConsultAgentEngine(toolExecutor, pruner, callLogRepository, new ObjectMapper(), props);

        List<ChatRequest> requests = new ArrayList<>();
        StreamingChatModel model = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                int t = requests.size() + 1;
                requests.add(request);
                if (t == 1) {
                    ToolExecutionRequest findReq = ToolExecutionRequest.builder()
                            .id("f1").name("find_files").arguments("{\"glob\":\"*.java\"}").build();
                    ToolExecutionRequest gitReq = ToolExecutionRequest.builder()
                            .id("g1").name("git_log").arguments("{\"limit\":5}").build();
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from(List.of(findReq, gitReq))).build());
                } else if (t == 2) {
                    ToolExecutionRequest dupFindReq = ToolExecutionRequest.builder()
                            .id("f2").name("find_files").arguments("{\"glob\":\"*.java\"}").build();
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from(List.of(dupFindReq))).build());
                } else {
                    handler.onPartialResponse("完成定位。");
                    handler.onCompleteResponse(ChatResponse.builder()
                            .aiMessage(AiMessage.from("完成定位。")).build());
                }
            }
        };

        var result = engine.run(
                model, projectRoot, "demo", null, List.of(), "查找文件",
                askCtx, new AtomicBoolean(false),
                new ConsultAgentEngine.AgentEventListener() {
                    @Override public void onToolEvent(ToolTraceItem item) {}
                    @Override public void onDelta(String text) {}
                }
        );

        assertThat(result.answerText()).isEqualTo("完成定位。");
        assertThat(result.toolTrace()).hasSize(3);
        assertThat(result.toolTrace().get(2).resultSummary()).isEqualTo("已跳过重复查询");
        assertThat(requests.getLast().messages().toString()).contains("src/Main.java").contains("本轮已执行过相同的只读查询");
    }
}
