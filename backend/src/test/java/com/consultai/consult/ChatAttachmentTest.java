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

    @Test void rejectsMismatchedImageTypeAndInvalidText() {
        assertThatThrownBy(() -> new ChatAttachment("a.png", new byte[]{1}).toMessage("查看"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> new ChatAttachment("a.txt", new byte[]{(byte) 255}).toMessage("查看"))
                .isInstanceOf(AppException.class);
    }
}
