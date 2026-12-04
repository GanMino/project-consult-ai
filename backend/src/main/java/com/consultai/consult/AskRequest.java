package com.consultai.consult;

import com.consultai.common.AppException;
import java.util.List;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AskRequest(
        @NotBlank(message = "问题内容不能为空")
        @Size(max = 16000, message = "单次提问不能超过 16000 个字符")
        String question,
        boolean deepThinking,
        ChatAttachment attachment,
        @Size(max = 6, message = "每次最多上传 6 个附件") List<ChatAttachment> attachments,
        @Size(max = 2, message = "最多选择两个关联工程") List<java.util.UUID> relatedProjectIds,
        String reasoningEffort
) {
    public List<ChatAttachment> files() {
        if (attachment == null) return attachments == null ? List.of() : attachments;
        if (attachments != null && !attachments.isEmpty()) {
            throw AppException.badRequest("INVALID_ATTACHMENT", "不能同时传入两种附件字段");
        }
        return List.of(attachment);
    }
}
