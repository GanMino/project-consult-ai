package com.consultai.consult;

import dev.langchain4j.data.message.TextContent;
import java.util.function.Function;
import java.util.UUID;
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
    public static final int MAX_KNOWLEDGE_NOTES_CHARS = 12_000;

    public SystemMessage buildSystemPrompt(String projectName, String projectOverview) {
        return buildSystemPrompt(projectName, projectOverview, null, null, true);
    }

    public SystemMessage buildSystemPrompt(
            String projectName,
            String projectOverview,
            String projectSystemPrompt,
            boolean canViewCode
    ) {
        return buildSystemPrompt(projectName, projectOverview, projectSystemPrompt, null, canViewCode);
    }

    public SystemMessage buildSystemPrompt(
            String projectName,
            String projectOverview,
            String projectSystemPrompt,
            String knowledgeNotes,
            boolean canViewCode
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是面向源码工程的代码咨询助手。当前咨询工程为《").append(projectName).append("》。\n")
                .append("工作准则：\n")
                .append("1. 探索策略（Search-First）：优先使用 find_files 按文件名定位或 search_code 搜索关键符号/配置，再用 read_file 精确读取相关片段，必要时用 list_dir 了解目录结构、用 git_log 核查近期提交变更。\n");

        sb.append("用户要求输出文件时，使用带文件名的 Markdown 围栏，如三反引号后写 js filename=脚本.js，正文放完整文件内容并闭合围栏。")
                .append("改写或交付脚本时先给出带文件名的完整脚本，再列改动点和需在目标环境验证的调用；勿声称已在 APP 中实际运行。展示流程、调用链或时序时，用闭合的 mermaid 代码块，流程图使用 flowchart，时序图使用 sequenceDiagram。用户明确需要 SVG 文件时，用 svg filename=图示.svg，生成自包含的 SVG，无外部资源、脚本或事件属性。\n");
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

        if (knowledgeNotes != null && !knowledgeNotes.isBlank()) {
            String trimmedKnowledge = knowledgeNotes.trim();
            if (trimmedKnowledge.length() > MAX_KNOWLEDGE_NOTES_CHARS) {
                trimmedKnowledge = trimmedKnowledge.substring(0, MAX_KNOWLEDGE_NOTES_CHARS) + "\n...(工程补充知识已截断)";
            }
            sb.append("## 工程补充业务与架构说明（管理员维护，优先参考）\n")
                    .append(trimmedKnowledge)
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
        return pruneHistory(history, null);
    }

    public List<ChatMessage> pruneHistory(List<MessageEntity> history,
            Function<UUID, ChatAttachment> loadAttachment) {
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
        boolean includedAttachment = false;

        for (int i = filtered.size() - 1; i >= 0 && collectedReverse.size() < maxMessages; i--) {
            MessageEntity msg = filtered.get(i);
            String text = msg.content().trim();
            if (totalChars + text.length() > MAX_HISTORY_CHARS) {
                break;
            }
            totalChars += text.length();
            if ("user".equalsIgnoreCase(msg.role())) {
                if (msg.attachments() != null && !msg.attachments().isEmpty() && loadAttachment != null && !includedAttachment) {
                    var withFile = ChatAttachment.message(text, msg.attachments().stream().map(f -> loadAttachment.apply(f.id())).toList());
                    collectedReverse.add(withFile);
                    totalChars += withFile.contents().stream().filter(TextContent.class::isInstance)
                            .map(TextContent.class::cast).mapToInt(c -> c.text().length()).sum() - text.length();
                    includedAttachment = true;
                } else {
                    String note = msg.attachments() == null || msg.attachments().isEmpty() ? "" : "\n附件：" +
                            String.join("、", msg.attachments().stream().map(ChatAttachment.Info::name).toList());
                    collectedReverse.add(UserMessage.from(text + note));
                }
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
