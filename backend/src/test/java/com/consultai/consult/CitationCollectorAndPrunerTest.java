package com.consultai.consult;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CitationCollectorAndPrunerTest {

    @Test
    void citationCollectorMergesLineRangesSortsByFrequencyAndCapsAt20() {
        CitationCollector collector = new CitationCollector();
        collector.recordRead("src/A.java", 50, 90);
        collector.recordRead("src/B.java", 10, 20);
        collector.recordRead("src/A.java", 10, 40);

        for (int i = 1; i <= 25; i++) {
            collector.recordRead("src/Extra" + i + ".java", 1, 10);
        }

        List<FileCitation> citations = collector.toCitations();
        assertThat(citations).hasSize(20);
        assertThat(citations.getFirst()).isEqualTo(new FileCitation("src/A.java", 10, 90));
        assertThat(citations.get(1)).isEqualTo(new FileCitation("src/B.java", 10, 20));
    }

    @Test
    void prunerTruncatesOverviewAndBoundsHistoryTurnsAndCharsWithoutToolTrace() {
        ConversationContextPruner pruner = new ConversationContextPruner();

        String longOverview = "x".repeat(9500);
        SystemMessage sys = pruner.buildSystemPrompt("demo-app", longOverview);
        assertThat(sys.text()).contains("demo-app").contains("...(工程概览已截断)");
        assertThat(sys.text().length()).isLessThan(9000);

        UUID convId = UUID.randomUUID();
        List<MessageEntity> history = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            history.add(new MessageEntity(
                    UUID.randomUUID(), convId, "user", "Q" + i + " " + "u".repeat(1500),
                    null, null, OffsetDateTime.now(ZoneOffset.UTC)
            ));
            history.add(new MessageEntity(
                    UUID.randomUUID(), convId, "assistant", "A" + i + " " + "a".repeat(1500),
                    List.of(new ToolTraceItem(1, "read_file", "path=Foo.java", "done", "huge-tool-output")),
                    null, OffsetDateTime.now(ZoneOffset.UTC)
            ));
        }

        List<ChatMessage> pruned = pruner.pruneHistory(history);
        assertThat(pruned.size()).isLessThanOrEqualTo(16);
        assertThat(pruned.getFirst()).isInstanceOf(UserMessage.class);
        assertThat(((AiMessage) pruned.getLast()).text()).startsWith("A12 ");
        int totalChars = pruned.stream().mapToInt(m -> m instanceof UserMessage u ? u.singleText().length() : ((AiMessage) m).text().length()).sum();
        assertThat(totalChars).isLessThanOrEqualTo(ConversationContextPruner.MAX_HISTORY_CHARS);
        assertThat(pruned.stream().noneMatch(m -> m.toString().contains("huge-tool-output"))).isTrue();
    }

    @Test
    void injectsProjectSystemPromptAndRedactsCodeLocationsWhenForbidden() {
        ConversationContextPruner pruner = new ConversationContextPruner();

        SystemMessage restricted = pruner.buildSystemPrompt(
                "DemoProject",
                "后端微服务",
                "始终先给一句话业务结论，再列出要点。",
                false
        );
        assertThat(restricted.text())
                .contains("## 工程全局输出约束")
                .contains("始终先给一句话业务结论，再列出要点。")
                .contains("当前用户无权查看代码位置")
                .contains("严禁输出源码文件路径");

        SystemMessage open = pruner.buildSystemPrompt("DemoProject", "后端微服务", null, true);
        assertThat(open.text())
                .contains("可验证的文件路径、行号区间")
                .doesNotContain("工程全局输出约束");

        SystemMessage withKnowledge = pruner.buildSystemPrompt(
                "DemoProject", "概览", null, "X".repeat(13000), true
        );
        assertThat(withKnowledge.text())
                .contains("## 工程补充业务与架构说明")
                .contains("...(工程补充知识已截断)");
    }
}
