package com.consultai.consult;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Builds the search-first system prompt and prunes conversation history by turn count
 * and character budget without replaying verbose historical {@code tool_trace} payloads.
 */
@Component
public class ConversationContextPruner {

    public static final int MAX_HISTORY_TURNS = 8;
    public static final int MAX_HISTORY_CHARS = 24_000;
    public static final int MAX_OVERVIEW_CHARS = 8_000;
    public static final int MAX_SYSTEM_PROMPT_CHARS = 8_000;

    public SystemMessage buildSystemPrompt(String projectName, String projectOverview) {
        return buildSystemPrompt(projectName, projectOverview, null, true);
    }

    public SystemMessage buildSystemPrompt(
            String projectName,
            String projectOverview,
            String projectSystemPrompt,
            boolean canViewCode
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是面向源码工程的代码咨询助手。当前咨询工程为《").append(projectName).append("》。\n")
                .append("工作准则：\n")
                .append("1. 探索策略（Search-First）：优先使用 search_code 搜索关键符号/配置，再用 read_file 精确读取相关片段，必要时用 list_dir 了解目录结构。\n");

        if (canViewCode) {
            sb.append("2. 绝对只读与客观准确：严禁编造文件路径、符号名称或代码行为；回答中只引用你实际通过工具读取过的真实文件与行号。\n")
                    .append("3. 工具安全边界：若某路径被沙箱或黑名单拒绝，尊重边界并向用户说明，不要重复尝试越界访问。\n")
                    .append("4. 表达风格：使用清晰简洁的中文工程表达，给出可验证的文件路径、行号区间与调用链说明。\n\n");
        } else {
            sb.append("2. 绝对只读与客观准确：严禁编造功能、符号或代码行为；所有结论必须基于你实际通过工具核实过的工程内容。\n")
                    .append("3. 工具安全边界：若某路径被沙箱或黑名单拒绝，尊重边界并向用户说明，不要重复尝试越界访问。\n")
                    .append("4. 表达风格与脱敏要求：使用清晰简洁的中文工程表达。当前用户无权查看代码位置，因此在最终回复正文中严禁输出源码文件路径、目录路径、文件名或具体行号区间，请从业务模块、功能职责与处理流程的角度清晰作答。\n\n");
        }

        if (projectSystemPrompt != null && !projectSystemPrompt.isBlank()) {
            String trimmedPrompt = projectSystemPrompt.trim();
            if (trimmedPrompt.length() > MAX_SYSTEM_PROMPT_CHARS) {
                trimmedPrompt = trimmedPrompt.substring(0, MAX_SYSTEM_PROMPT_CHARS);
            }
            sb.append("## 工程全局输出约束（在遵守安全边界的前提下严格执行）\n")
                    .append(trimmedPrompt)
                    .append("\n\n");
        }

        if (projectOverview != null && !projectOverview.isBlank()) {
            String trimmed = projectOverview.trim();
            if (trimmed.length() > MAX_OVERVIEW_CHARS) {
                trimmed = trimmed.substring(0, MAX_OVERVIEW_CHARS) + "\n...(工程概览已截断)";
            }
            sb.append("以下是该工程的概览信息：\n").append(trimmed);
        } else {
            sb.append("该工程暂未生成概览信息，请直接通过 list_dir 与 search_code 开始探索。");
        }
        return SystemMessage.from(sb.toString());
    }

    public List<ChatMessage> pruneHistory(List<MessageEntity> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        List<MessageEntity> filtered = history.stream()
                .filter(m -> "user".equalsIgnoreCase(m.role()) || "assistant".equalsIgnoreCase(m.role()))
                .filter(m -> m.content() != null && !m.content().isBlank())
                .toList();

        List<ChatMessage> collectedReverse = new ArrayList<>();
        int maxMessages = MAX_HISTORY_TURNS * 2;
        int totalChars = 0;

        for (int i = filtered.size() - 1; i >= 0 && collectedReverse.size() < maxMessages; i--) {
            MessageEntity msg = filtered.get(i);
            String text = msg.content().trim();
            if (totalChars + text.length() > MAX_HISTORY_CHARS) {
                break;
            }
            totalChars += text.length();
            if ("user".equalsIgnoreCase(msg.role())) {
                collectedReverse.add(UserMessage.from(text));
            } else {
                collectedReverse.add(AiMessage.from(text));
            }
        }

        Collections.reverse(collectedReverse);
        // Ensure pruned history does not start with a dangling assistant reply
        while (!collectedReverse.isEmpty() && collectedReverse.getFirst() instanceof AiMessage) {
            collectedReverse.removeFirst();
        }
        return List.copyOf(collectedReverse);
    }
}
