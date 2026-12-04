package com.consultai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.FinishReason;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class SolResponsesModelTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"low", "medium", "high", "xhigh"})
    void replaysEncryptedReasoningAndToolOutputAndReportsTruncation(String effort) throws Exception {
        var requests = new LinkedBlockingQueue<JsonNode>();
        var frames = new LinkedBlockingQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            requests.add(new ObjectMapper().readTree(exchange.getRequestBody()));
            var bytes = frames.remove().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var cfg = new LlmConfigEntity(null, "Sol", "openai", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/",
                    null, "gpt-6.2-sol", 0.2, 1024, false, true, null);
            var model = new ChatModelFactory().createStreamingChatModel(cfg, "dummy", Duration.ofSeconds(5), effort);
            var messages = new ArrayList<ChatMessage>();
            messages.add(UserMessage.from(TextContent.from("inspect"), ImageContent.from("AQ==", "image/png", ImageContent.DetailLevel.HIGH)));
            var tool = ToolSpecification.builder().name("read_file").description("Read a file").parameters(
                    JsonObjectSchema.builder().addStringProperty("path").required("path").build()).build();
            frames.add("""
                    data: {"type":"response.completed","response":{"output":[{"type":"reasoning","encrypted_content":"opaque"},{"type":"function_call","name":"read_file","arguments":"{}","call_id":"call_1"}]}}

                    """);
            var text = new StringBuilder();
            var first = turn(model, messages, List.of(tool), text);
            assertThat(first.finishReason()).isEqualTo(FinishReason.TOOL_EXECUTION);
            var request = requests.remove();
            assertThat(request.at("/input/0/content/1/detail").asText()).isEqualTo("high");
            assertThat(request.at("/tools/0/parameters/required/0").asText()).isEqualTo("path");
            assertThat(request.path("max_output_tokens").asInt()).isEqualTo(1024);
            assertThat(request.at("/reasoning/effort").asText(null)).isEqualTo(effort);
            assertThat(request.has("temperature")).isFalse();

            messages.add(first.aiMessage());
            messages.add(ToolExecutionResultMessage.from(first.aiMessage().toolExecutionRequests().getFirst(), "sample"));
            frames.add("""
                    data: {"type":"response.output_text.delta","delta":"some"}

                    data: {"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[{"type":"message","content":[{"type":"output_text","text":"some"}]}],"usage":{"input_tokens":11,"output_tokens":7}}}

                    """);
            var result = turn(model, messages, List.of(), text);
            assertThat(text.toString()).isEqualTo("some");
            assertThat(result.aiMessage().text()).isEqualTo("some");
            assertThat(result.finishReason()).isEqualTo(FinishReason.LENGTH);
            assertThat(result.tokenUsage().outputTokenCount()).isEqualTo(7);
            var second = requests.remove();
            assertThat(second.at("/reasoning/effort").asText(null)).isEqualTo(effort);
            assertThat(second.has("tools")).isFalse();
            assertThat(second.at("/input/1/encrypted_content").asText()).isEqualTo("opaque");
            assertThat(second.at("/input/2/call_id").asText()).isEqualTo("call_1");
            assertThat(second.at("/input/3/call_id").asText()).isEqualTo("call_1");
            assertThat(second.at("/input/3/output").asText()).isEqualTo("sample");

            frames.add("data: [DONE]\n\n");
            assertThatThrownBy(() -> turn(model, messages, List.of(), text))
                    .hasRootCauseMessage("Responses API 流在完成事件前中断");
        } finally {
            server.stop(0);
        }
    }

    private ChatResponse turn(dev.langchain4j.model.chat.StreamingChatModel model, List<ChatMessage> messages, List<ToolSpecification> tools,
                              StringBuilder text) throws Exception {
        var done = new CompletableFuture<ChatResponse>();
        model.chat(ChatRequest.builder().messages(messages).toolSpecifications(tools).build(), new StreamingChatResponseHandler() {
            public void onPartialResponse(String delta) { text.append(delta); }
            public void onCompleteResponse(ChatResponse response) { done.complete(response); }
            public void onError(Throwable error) { done.completeExceptionally(error); }
        });
        return done.get(8, TimeUnit.SECONDS);
    }
}
