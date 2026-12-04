package com.consultai.consult;

import dev.langchain4j.data.message.Content;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import com.consultai.common.AppException;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

public record ChatAttachment(String name, byte[] data) {
    public static final int MAX_BYTES = 100 * 1024 * 1024;
    public record Info(String name, String mediaType, UUID id) {}

    public static UserMessage message(String question, List<ChatAttachment> files) {
        if (files.size() > 6) throw invalid("每次最多处理 6 个附件");
        var contents = new ArrayList<Content>();
        contents.add(TextContent.from(question));
        for (ChatAttachment file : files) {
            if (file == null) throw invalid("附件不能为空");
            contents.addAll(file.toMessage("").contents());
        }
        return UserMessage.from(contents);
    }

    /** Match explicit filenames against the whole conversation, newest copy first. */
    static List<ChatAttachment> references(String question, List<MessageEntity> history,
            Function<UUID, ChatAttachment> loader, UserMessage current) {
        if (loader == null || history == null) return List.of();
        var selected = new LinkedHashMap<String, Info>();
        String query = question.toLowerCase(Locale.ROOT);
        for (MessageEntity message : history.reversed()) {
            if (message.attachments() == null) continue;
            for (Info file : message.attachments()) {
                if (!query.contains(file.name().toLowerCase(Locale.ROOT))) continue;
                String label = "\n\n附件：" + file.name();
                boolean newUpload = current != null && current.contents().stream().anyMatch(content ->
                        content instanceof TextContent text && (text.text().equals(label) || text.text().startsWith(label + "\n")));
                if (!newUpload) selected.putIfAbsent(file.name(), file);
            }
        }
        if (selected.size() > 6) throw invalid("请分批引用，每次最多 6 个历史附件");
        return selected.values().stream().map(info -> loader.apply(info.id())).toList();
    }

    public Info info() {
        if (name == null || name.isBlank() || name.length() > 200 || name.matches("(?s).*[\\p{Cntrl}/\\\\].*"))
            throw invalid("附件名称无效");
        if (data == null || data.length == 0 || data.length > MAX_BYTES)
            throw invalid("附件大小须在 1 字节至 100 MiB 之间");
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String type = switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "txt", "md", "csv", "json", "xml", "yaml", "yml", "log", "java", "js", "ts",
                 "py", "sql", "css", "html", "vue", "properties", "sh" -> "text/plain";
            default -> throw invalid("支持 PNG、JPEG、WebP 图片和 UTF-8 文本、代码文件");
        };
        String signature = HexFormat.of().formatHex(data, 0, Math.min(data.length, 12));
        boolean valid = switch (type) {
            case "image/png" -> signature.startsWith("89504e470d0a1a0a");
            case "image/jpeg" -> signature.startsWith("ffd8ff");
            case "image/webp" -> signature.startsWith("52494646") && signature.endsWith("57454250");
            default -> true;
        };
        if (!valid) throw invalid("图片内容与文件格式不匹配");
        return new Info(name, type, null);
    }

    public UserMessage toMessage(String question) {
        Info info = info();
        String label = question + "\n\n附件：" + name;
        if (info.mediaType().startsWith("image/")) {
            return UserMessage.from(TextContent.from(label),
                    ImageContent.from(Base64.getEncoder().encodeToString(data), info.mediaType(), ImageContent.DetailLevel.HIGH));
        }
        boolean logFile = name.toLowerCase(Locale.ROOT).endsWith(".log");
        String text = decodeText(logFile);
        if (text.length() > 32000) {
            if (!logFile) {
                return UserMessage.from(label + "\n长文本摘录（原文件共 " + text.length() + " 个字符）：\n"
                        + text.substring(0, safeBoundary(text, 16000)) + "\n[… 已省略 …]\n"
                        + text.substring(safeBoundary(text, text.length() - 15000)));
            }
            return UserMessage.from(label + "\n长日志摘录（原文件共 " + text.length()
                    + " 个字符，仅展示开头、匹配到的异常附近及结尾，部分内容已省略）：\n" + excerptLog(text));
        }
        return UserMessage.from(label + "\n以下是附件原文：\n" + text);
    }

    private String decodeText(boolean logFile) {
        ByteBuffer bytes = ByteBuffer.wrap(data);
        Charset charset = StandardCharsets.UTF_8;
        if (logFile && data.length >= 2 && (bytes.getShort(0) == (short) 0xfeff || bytes.getShort(0) == (short) 0xfffe)) {
            charset = StandardCharsets.UTF_16;
        }
        try {
            String text;
            try {
                text = charset.newDecoder().decode(bytes).toString();
            } catch (CharacterCodingException ex) {
                if (!logFile || charset != StandardCharsets.UTF_8) throw ex;
                bytes.rewind();
                text = Charset.forName("GB18030").newDecoder().decode(bytes).toString();
            }
            if (text.indexOf('\0') >= 0) throw invalid(name + "：文件含有空字符，请确认是文本或导出为 UTF-8");
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException ex) {
            throw invalid(name + "：无法识别文本编码，请将文件另存为 UTF-8 后重试");
        }
    }

    private static final Pattern ERROR_MARKER = Pattern.compile("(?i)\\b(?:ERROR|FATAL|caused by)\\b|Exception\\b|报错|异常");

    private static String excerptLog(String text) {
        final String gap = "\n[… 已省略 …]\n";
        int headEnd = safeBoundary(text, 4000);
        int tailStart = safeBoundary(text, text.length() - 8000);
        StringBuilder result = new StringBuilder(text.substring(0, headEnd));
        var matches = ERROR_MARKER.matcher(text);
        int cursor = headEnd;
        while (cursor < tailStart && matches.find(cursor) && matches.start() < tailStart) {
            int from = Math.max(cursor, safeBoundary(text, matches.start() - 300));
            int to = Math.min(tailStart, safeBoundary(text, matches.end() + 1600));
            if (result.length() + gap.length() + to - from > 23000) break;
            if (from > cursor) result.append(gap);
            result.append(text, from, to);
            cursor = to;
        }
        if (cursor < tailStart) result.append(gap);
        return result.append(text, tailStart, text.length()).toString();
    }

    private static int safeBoundary(String text, int index) {
        int offset = Math.clamp(index, 0, text.length());
        return offset < text.length() && offset > 0 && Character.isLowSurrogate(text.charAt(offset)) ? offset - 1 : offset;
    }

    private static AppException invalid(String message) {
        return AppException.badRequest("INVALID_ATTACHMENT", message);
    }
}
