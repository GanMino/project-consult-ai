package com.consultai.consult;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Compacts older {@link ToolExecutionResultMessage} payloads within a single multi-step Agent turn
 * while preserving exact tool-call IDs/names and keeping the most recent tool rounds intact.
 */
final class TurnContextCompactor {

    static final int KEEP_RECENT_TOOL_ROUNDS = 6;
    static final int MIN_RECENT_TOOL_ROUNDS = 2;
    static final int MAX_TURN_TOOL_CHARS = 48_000;
    static final int COMPACT_THRESHOLD_CHARS = 400;
    static final int COMPACT_PREVIEW_CHARS = 240;

    private record ToolRound(List<Integer> resultIndices, int totalChars) {}

    private TurnContextCompactor() {
    }

    static List<ChatMessage> compact(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }

        List<ToolRound> rounds = collectRounds(messages);
        if (rounds.size() <= MIN_RECENT_TOOL_ROUNDS) {
            return List.copyOf(messages);
        }

        int totalRounds = rounds.size();
        boolean[] compactRound = new boolean[totalRounds];
        int remainingChars = 0;

        for (int i = 0; i < totalRounds; i++) {
            if (i < totalRounds - KEEP_RECENT_TOOL_ROUNDS) {
                compactRound[i] = true;
            } else {
                remainingChars += rounds.get(i).totalChars();
            }
        }

        int earliestUncompacted = Math.max(0, totalRounds - KEEP_RECENT_TOOL_ROUNDS);
        int keepFloor = Math.max(0, totalRounds - MIN_RECENT_TOOL_ROUNDS);
        while (remainingChars > MAX_TURN_TOOL_CHARS && earliestUncompacted < keepFloor) {
            compactRound[earliestUncompacted] = true;
            remainingChars -= rounds.get(earliestUncompacted).totalChars();
            earliestUncompacted++;
        }

        Set<Integer> indicesToCompact = new HashSet<>();
        for (int i = 0; i < totalRounds; i++) {
            if (compactRound[i]) {
                indicesToCompact.addAll(rounds.get(i).resultIndices());
            }
        }
        if (indicesToCompact.isEmpty()) {
            return List.copyOf(messages);
        }

        List<ChatMessage> out = new ArrayList<>(messages.size());
        for (int idx = 0; idx < messages.size(); idx++) {
            ChatMessage msg = messages.get(idx);
            if (indicesToCompact.contains(idx) && msg instanceof ToolExecutionResultMessage toolMsg) {
                String raw = toolMsg.text();
                if (raw != null && raw.length() > COMPACT_THRESHOLD_CHARS) {
                    out.add(ToolExecutionResultMessage.from(toolMsg.id(), toolMsg.toolName(), summarize(raw)));
                    continue;
                }
            }
            out.add(msg);
        }
        return List.copyOf(out);
    }

    private static List<ToolRound> collectRounds(List<ChatMessage> messages) {
        List<ToolRound> rounds = new ArrayList<>();
        int i = 0;
        while (i < messages.size()) {
            ChatMessage msg = messages.get(i);
            if (msg instanceof AiMessage ai && ai.hasToolExecutionRequests()) {
                List<Integer> indices = new ArrayList<>();
                int chars = 0;
                int j = i + 1;
                while (j < messages.size() && messages.get(j) instanceof ToolExecutionResultMessage result) {
                    indices.add(j);
                    if (result.text() != null) {
                        chars += result.text().length();
                    }
                    j++;
                }
                if (!indices.isEmpty()) {
                    rounds.add(new ToolRound(indices, chars));
                }
                i = j;
            } else {
                i++;
            }
        }
        return rounds;
    }

    private static String summarize(String text) {
        String normalized = text.replace("\r", "").trim();
        String firstNonBlank = "";
        for (String line : normalized.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                firstNonBlank = trimmed;
                break;
            }
        }
        String preview = firstNonBlank.isEmpty() ? normalized : firstNonBlank;
        if (preview.length() > COMPACT_PREVIEW_CHARS) {
            preview = preview.substring(0, COMPACT_PREVIEW_CHARS) + "...";
        }
        return "[已压缩早期工具输出 · 原长 " + text.length() + " 字符] " + preview
                + "\n...(如需原文请按具体路径与行号重新读取)";
    }
}
