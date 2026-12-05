package com.consultai.consult;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TurnContextCompactorTest {

    @Test
    void leavesRecentToolRoundsUntouchedWhenWithinCountAndBudget() {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from("system"));
        messages.add(UserMessage.from("question"));
        for (int i = 1; i <= 4; i++) {
            ToolExecutionRequest req = ToolExecutionRequest.builder()
                    .id("call-" + i).name("read_file").arguments("{\"path\":\"A.java\"}").build();
            messages.add(AiMessage.from(List.of(req)));
            messages.add(ToolExecutionResultMessage.from(req, "content-" + i + "-" + "x".repeat(600)));
        }

        List<ChatMessage> compacted = TurnContextCompactor.compact(messages);
        assertThat(compacted).hasSameSizeAs(messages);
        ToolExecutionResultMessage firstToolRes = (ToolExecutionResultMessage) compacted.get(3);
        assertThat(firstToolRes.text()).startsWith("content-1-");
    }

    @Test
    void compactsRoundsOlderThanKeepRecentCountWhilePreservingToolIds() {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from("system"));
        messages.add(UserMessage.from("question"));
        int totalRounds = 8;
        for (int i = 1; i <= totalRounds; i++) {
            ToolExecutionRequest req = ToolExecutionRequest.builder()
                    .id("id-" + i).name("search_code").arguments("{\"pattern\":\"k" + i + "\"}").build();
            messages.add(AiMessage.from(List.of(req)));
            messages.add(ToolExecutionResultMessage.from(req, "line-" + i + "\n" + "a".repeat(800)));
        }

        List<ChatMessage> compacted = TurnContextCompactor.compact(messages);
        // Round 1 & 2 (indices 3 and 5) should be compacted; round 3..8 (last 6 rounds) stay intact
        ToolExecutionResultMessage round1Res = (ToolExecutionResultMessage) compacted.get(3);
        assertThat(round1Res.id()).isEqualTo("id-1");
        assertThat(round1Res.toolName()).isEqualTo("search_code");
        assertThat(round1Res.text()).contains("[已压缩早期工具输出").contains("line-1");

        ToolExecutionResultMessage round3Res = (ToolExecutionResultMessage) compacted.get(7);
        assertThat(round3Res.text()).doesNotContain("[已压缩早期工具输出");
    }

    @Test
    void compactsOlderRoundsDownToMinKeepWhenCharacterBudgetExceeded() {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from("system"));
        messages.add(UserMessage.from("question"));
        for (int i = 1; i <= 5; i++) {
            ToolExecutionRequest req = ToolExecutionRequest.builder()
                    .id("big-" + i).name("read_file").arguments("{\"path\":\"F" + i + ".java\"}").build();
            messages.add(AiMessage.from(List.of(req)));
            messages.add(ToolExecutionResultMessage.from(req, "file-" + i + "\n" + "z".repeat(15_000)));
        }

        List<ChatMessage> compacted = TurnContextCompactor.compact(messages);
        // 5 * 15k = 75k > 48k, so oldest rounds (1..2) are compacted leaving <= 3 rounds (~45k) or down to MIN=2 rounds
        ToolExecutionResultMessage round1 = (ToolExecutionResultMessage) compacted.get(3);
        ToolExecutionResultMessage round5 = (ToolExecutionResultMessage) compacted.get(compacted.size() - 1);
        assertThat(round1.text()).contains("[已压缩早期工具输出");
        assertThat(round5.text()).doesNotContain("[已压缩早期工具输出");
    }
}
