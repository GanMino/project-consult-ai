package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.common.AppException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestPart;
import java.io.IOException;
import java.util.ArrayList;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * End-user code consultation endpoints (conversations, messages, SSE Q&A, cancellation).
 */
@RestController
@RequestMapping("/api/conversations")
public class ConsultController {

    private final ConsultService consultService;

    public ConsultController(ConsultService consultService) {
        this.consultService = consultService;
    }

    @GetMapping
    public List<ConversationDto> listConversations(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(value = "projectId", required = false) UUID projectId
    ) {
        return consultService.listConversations(user, projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationDto createConversation(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateConversationRequest request
    ) {
        return consultService.createConversation(user, request);
    }

    @DeleteMapping("/{id}")
    public Map<String, String> deleteConversation(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        consultService.deleteConversation(user.id(), id);
        return Map.of("message", "会话已删除");
    }

    @PatchMapping("/{id}")
    public ConversationDto renameConversation(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id,
            @Valid @RequestBody RenameConversationRequest request
    ) {
        return consultService.renameConversation(user, id, request.title());
    }

    @GetMapping("/{id}/messages")
    public List<MessageDto> listMessages(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        return consultService.listMessages(user, id);
    }

    @GetMapping("/{id}/messages/{messageId}/attachment")
    public org.springframework.http.ResponseEntity<byte[]> attachment(@AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id, @PathVariable UUID messageId, @RequestParam(required = false) UUID attachmentId) {
        ChatAttachment file = consultService.attachment(user, id, messageId, attachmentId == null ? messageId : attachmentId);
        return org.springframework.http.ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.info().mediaType()))
                .header("Content-Disposition", org.springframework.http.ContentDisposition.attachment()
                        .filename(file.name(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .header("Cache-Control", "private, no-store").body(file.data());
    }

    @PostMapping(value = "/{id}/ask", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter ask(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id,
            @Valid @RequestBody AskRequest request,
            HttpServletResponse response
    ) {
        return askFiles(user, id, request, request.files(), response);
    }

    @PostMapping(value = "/{id}/ask", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askWithFiles(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
            @Valid @RequestPart("request") AskRequest request, @RequestPart("files") List<MultipartFile> files,
            HttpServletResponse response) throws IOException {
        if (!request.files().isEmpty() || files.size() > 6) {
            throw AppException.badRequest("INVALID_ATTACHMENT", "请通过文件字段上传附件，每次最多 6 个");
        }
        for (MultipartFile file : files) {
            if (file.isEmpty() || file.getSize() > ChatAttachment.MAX_BYTES) {
                throw AppException.badRequest("INVALID_ATTACHMENT", "附件大小须在 1 字节至 100 MiB 之间");
            }
        }
        var attachments = new ArrayList<ChatAttachment>(files.size());
        for (MultipartFile file : files) {
            attachments.add(new ChatAttachment(file.getOriginalFilename(), file.getBytes()));
        }
        return askFiles(user, id, request, attachments, response);
    }

    private SseEmitter askFiles(AuthenticatedUser user, UUID id, AskRequest request, List<ChatAttachment> files,
            HttpServletResponse response) {
        if (request.relatedProjectIds() == null && request.reasoningEffort() == null)
            return consultService.askStream(user, id, request.question(), request.deepThinking(), files, response);
        return consultService.askStream(user, id, request.question(), request.deepThinking(), files, request.relatedProjectIds(), request.reasoningEffort(), response);
    }

    @GetMapping("/{id}/run")
    public ConsultService.RunSnapshot currentRun(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return consultService.currentRun(user, id);
    }

    @PostMapping(value = "/{id}/messages/{messageId}/continue", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter continueAnswer(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
            @PathVariable UUID messageId, @RequestParam int offset, @RequestParam(required = false) String reasoningEffort, HttpServletResponse response) {
        return consultService.continueAnswer(user, id, messageId, offset, reasoningEffort, response);
    }

    @PostMapping("/{id}/cancel")
    public Map<String, Boolean> cancel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        boolean cancelled = consultService.cancelStream(user.id(), id);
        return Map.of("cancelled", cancelled);
    }
}
