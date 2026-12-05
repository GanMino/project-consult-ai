package com.consultai.project;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Unauthenticated webhook endpoint allowing Git servers (Gogs/GitHub/GitLab) to trigger project pull refreshes.
 */
@RestController
@RequestMapping("/api/webhooks/projects")
public class ProjectWebhookController {

    private final ProjectService projectService;

    public ProjectWebhookController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @PostMapping("/{id}/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> refresh(
            @PathVariable UUID id,
            @RequestBody(required = false) byte[] rawBody,
            @RequestHeader(value = "X-Webhook-Token", required = false) String tokenHeader,
            @RequestHeader(value = "X-Gogs-Signature", required = false) String gogsSignature,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String hubSignature256
    ) {
        return projectService.triggerWebhookRefresh(id, rawBody, tokenHeader, gogsSignature, hubSignature256);
    }
}
