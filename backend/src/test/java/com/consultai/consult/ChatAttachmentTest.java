package com.consultai.consult;

import com.consultai.common.AppException;
import dev.langchain4j.data.message.ImageContent;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ChatAttachmentTest {
    @Test void sendsUtf8AsTextAndImagesAsMultimodalContent() {
        var text = new ChatAttachment("输入.csv", "名称,数量".getBytes(StandardCharsets.UTF_8));
        assertThat(text.toMessage("读取").singleText()).contains("名称,数量");
        var png = new ChatAttachment("截图.png", HexFormat.of().parseHex("89504e470d0a1a0a"));
        assertThat(png.toMessage("查看").contents().get(1)).isInstanceOfSatisfying(ImageContent.class,
                image -> assertThat(image.detailLevel()).isEqualTo(ImageContent.DetailLevel.HIGH));
    }

    @Test void matchesNamedFilesAcrossMessagesAndKeepsNewestCopy() {
        var oldId = java.util.UUID.randomUUID();
        var newerId = java.util.UUID.randomUUID();
        var logId = java.util.UUID.randomUUID();
        var old = new MessageEntity(null, null, "user", "old", null, null, null, null, null, java.util.List.of(
                new ChatAttachment.Info("version.txt", "text/plain", oldId), new ChatAttachment.Info("run.log", "text/plain", logId)));
        var newer = new MessageEntity(null, null, "user", "new", null, null, null, null, null, java.util.List.of(
                new ChatAttachment.Info("version.txt", "text/plain", newerId)));
        var ids = new java.util.ArrayList<java.util.UUID>();
        var files = ChatAttachment.references("比较 version.txt 与 run.log", java.util.List.of(old, newer), id -> {
            ids.add(id);
            return new ChatAttachment(id.equals(newerId) ? "version.txt" : "run.log", "test".getBytes(StandardCharsets.UTF_8));
        }, null);
        assertThat(ids).containsExactly(newerId, logId);
        assertThat(ChatAttachment.message("比较", files).contents()).hasSize(3);
    }

    @Test void readsTwoLargeLogsAndRetainsMiddleErrorsWithoutChangingTheOriginalBytes() {
        String edge = "INFO heartbeat\n".repeat(16000);
        String log = edge + "ERROR 审批失败\nCaused by: example.Failure\n" + edge + "最后一行";
        var gbk = new ChatAttachment("oa.log", log.getBytes(java.nio.charset.Charset.forName("GBK")));
        var utf8 = new ChatAttachment("api.log", (log + "INFO heartbeat\n".repeat(6800)).getBytes(StandardCharsets.UTF_8));
        var contents = ChatAttachment.message("分析报错", java.util.List.of(gbk, utf8)).contents();
        assertThat(contents).hasSize(3);
        for (var content : contents.subList(1, 3)) {
            String excerpt = ((dev.langchain4j.data.message.TextContent) content).text();
            assertThat(excerpt).contains("长日志摘录", "ERROR 审批失败", "example.Failure").hasSizeLessThan(32150);
        }
        assertThat(gbk.data()).isEqualTo(log.getBytes(java.nio.charset.Charset.forName("GBK")));
        assertThat(new ChatAttachment("server.log", "中文日志".getBytes(StandardCharsets.UTF_16)).toMessage("").singleText())
                .contains("中文日志");
    }

    @Test void rejectsMismatchedImageTypeAndInvalidText() {
        assertThatThrownBy(() -> new ChatAttachment("a.png", new byte[]{1}).toMessage("查看"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> new ChatAttachment("a.txt", new byte[]{(byte) 255}).toMessage("查看"))
                .isInstanceOf(AppException.class);
    }
}
