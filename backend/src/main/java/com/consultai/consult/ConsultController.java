package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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

    @PostMapping(value = "/{id}/ask", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter ask(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id,
            @Valid @RequestBody AskRequest request,
            HttpServletResponse response
    ) {
        return consultService.askStream(user, id, request.question(), request.deepThinking(), request.files(), response);
    }

    @GetMapping("/{id}/run")
    public ConsultService.RunSnapshot currentRun(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return consultService.currentRun(user, id);
    }

    @PostMapping(value = "/{id}/messages/{messageId}/continue", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter continueAnswer(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
            @PathVariable UUID messageId, @RequestParam int offset, HttpServletResponse response) {
        return consultService.continueAnswer(user, id, messageId, offset, response);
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
