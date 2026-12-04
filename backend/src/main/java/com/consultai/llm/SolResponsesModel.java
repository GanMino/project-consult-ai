package com.consultai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.openai.internal.OpenAiUtils;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** One instance per ask. Replay the provider's encrypted reasoning alongside its tool calls. */
final class SolResponsesModel implements StreamingChatModel {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private final Map<AiMessage, JsonNode> toolTurns = new IdentityHashMap<>();
    private final LlmConfigEntity config;
    private final String apiKey;
    private final Duration timeout;

    private final String effort;

    SolResponsesModel(LlmConfigEntity config, String apiKey, Duration timeout, String effort) {
        this.effort = effort;
        this.config = config;
        this.apiKey = apiKey;
        this.timeout = timeout;
    }

    @Override
    public void chat(ChatRequest turn, StreamingChatResponseHandler handler) {
        Thread.startVirtualThread(() -> {
            try {
                var base = config.baseUrl() == null ? "https://api.openai.com/v1" : config.baseUrl();
                var request = HttpRequest.newBuilder(URI.create(base.replaceAll("/+$", "") + "/responses"))
                        .timeout(timeout).header("Authorization", "Bearer " + apiKey)
                        .header("Content-Type", "application/json").header("Accept", "text/event-stream")
                        .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload(turn)))).build();
                var events = new Events(handler);
                var exchange = HTTP.sendAsync(request, info -> info.statusCode() == 200
                        ? HttpResponse.BodySubscribers.fromLineSubscriber(events, ignored -> "", StandardCharsets.UTF_8, null)
                        : HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8));
                HttpResponse<String> response;
                try {
                    response = exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                } finally {
                    if (!exchange.isDone()) exchange.cancel(true);
                }
                if (response.statusCode() != 200) {
                    throw new IOException("Responses API HTTP " + response.statusCode() + ": " + response.body());
                }
                if (events.response == null) throw new IOException("Responses API 流在完成事件前中断");
                handler.onCompleteResponse(toChatResponse(events.response));
            } catch (Exception ex) {
                handler.onError(ex);
            }
        });
    }

    private ObjectNode payload(ChatRequest turn) {
        var body = JSON.createObjectNode().put("model", config.modelName()).put("stream", true).put("store", false);
        if (effort != null) body.putObject("reasoning").put("effort", effort);
        body.putArray("include").add("reasoning.encrypted_content");
        if (config.maxTokens() != null) body.put("max_output_tokens", config.maxTokens());
        var input = body.putArray("input");
        for (var message : turn.messages()) {
            switch (message) {
                case SystemMessage system -> input.addObject().put("role", "system").put("content", system.text());
                case UserMessage user -> {
                    var content = input.addObject().put("role", "user").putArray("content");
                    for (var part : user.contents()) {
                        if (part instanceof TextContent text) {
                            content.addObject().put("type", "input_text").put("text", text.text());
                        } else if (part instanceof ImageContent image) {
                            var data = image.image();
                            var url = data.url() == null ? "data:" + data.mimeType() + ";base64," + data.base64Data() : data.url().toString();
                            content.addObject().put("type", "input_image").put("image_url", url)
                                    .put("detail", image.detailLevel().name().toLowerCase(Locale.ROOT));
                        } else throw new IllegalArgumentException("不支持的输入内容：" + part.type());
                    }
                }
                case AiMessage ai -> {
                    if (ai.hasToolExecutionRequests()) {
                        var items = Objects.requireNonNull(toolTurns.get(ai), "缺少工具调用上下文");
                        items.forEach(input::add);
                    } else input.addObject().put("role", "assistant").put("content", ai.text());
                }
                case ToolExecutionResultMessage result -> input.addObject().put("type", "function_call_output")
                        .put("call_id", result.id()).put("output", result.text());
                default -> throw new IllegalArgumentException("不支持的消息：" + message.type());
            }
        }
        if (turn.toolSpecifications() != null && !turn.toolSpecifications().isEmpty()) {
            var tools = body.putArray("tools");
            for (var tool : OpenAiUtils.toTools(turn.toolSpecifications(), false)) {
                var f = tool.function();
                tools.addObject().put("type", "function").put("name", f.name()).put("description", f.description())
                        .put("strict", false).set("parameters", JSON.valueToTree(f.parameters()));
            }
        }
        return body;
    }

    private ChatResponse toChatResponse(JsonNode response) {
        var text = new StringBuilder();
        var calls = new ArrayList<ToolExecutionRequest>();
        for (var item : response.path("output")) {
            switch (item.path("type").asText()) {
                case "function_call" -> calls.add(ToolExecutionRequest.builder().id(item.required("call_id").asText())
                        .name(item.required("name").asText()).arguments(item.required("arguments").asText()).build());
                case "message" -> item.path("content").forEach(part -> text.append(part.path("text").asText(part.path("refusal").asText(""))));
            }
        }
        var ai = calls.isEmpty() ? AiMessage.from(text.toString()) : AiMessage.from(text.toString(), calls);
        if (!calls.isEmpty()) toolTurns.put(ai, response.required("output"));
        var reason = calls.isEmpty() ? FinishReason.STOP : FinishReason.TOOL_EXECUTION;
        if ("incomplete".equals(response.path("status").asText())) {
            reason = "max_output_tokens".equals(response.at("/incomplete_details/reason").asText())
                    ? FinishReason.LENGTH : FinishReason.CONTENT_FILTER;
        }
        var result = ChatResponse.builder().id(response.path("id").asText()).aiMessage(ai).finishReason(reason);
        var usage = response.path("usage");
        if (usage.isObject()) result.tokenUsage(new TokenUsage(usage.path("input_tokens").asInt(), usage.path("output_tokens").asInt()));
        return result.build();
    }

    private static final class Events implements Flow.Subscriber<String> {
        private final StreamingChatResponseHandler handler;
        private final StringBuilder data = new StringBuilder();
        private JsonNode response;

        Events(StreamingChatResponseHandler handler) { this.handler = handler; }
        public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
        public void onNext(String line) {
            if (line.startsWith("data:")) {
                data.append(line.substring(5).stripLeading()).append('\n');
            } else if (line.isEmpty() && !data.isEmpty()) {
                var frame = data.toString().strip();
                data.setLength(0);
                if ("[DONE]".equals(frame)) return;
                try {
                    var event = JSON.readTree(frame);
                    switch (event.path("type").asText()) {
                        case "response.output_text.delta", "response.refusal.delta" -> handler.onPartialResponse(event.path("delta").asText());
                        case "response.completed", "response.incomplete" -> response = event.required("response");
                        case "response.failed", "error" -> throw new IllegalStateException(event.path("message")
                                .asText(event.at("/response/error/message").asText("Responses API 请求失败")));
                    }
                } catch (IOException ex) {
                    throw new IllegalStateException("读取 Responses API 事件失败", ex);
                }
            }
        }
        public void onError(Throwable error) { /* Propagated by the HTTP exchange. */ }
        public void onComplete() { if (!data.isEmpty()) onNext(""); }
    }
}
