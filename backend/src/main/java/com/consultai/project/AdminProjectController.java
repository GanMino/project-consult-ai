package com.consultai.project;

import com.consultai.auth.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Administrator endpoints for project ingestion, metadata updates, refresh, and soft deletion.
 */
@RestController
@RequestMapping("/api/admin/projects")
public class AdminProjectController {

    private final ProjectService projectService;
    private final ProjectPromptGeneratorService promptGeneratorService;

    public AdminProjectController(
            ProjectService projectService,
            ProjectPromptGeneratorService promptGeneratorService
    ) {
        this.projectService = projectService;
        this.promptGeneratorService = promptGeneratorService;
    }

    @GetMapping
    public List<AdminProjectDto> listAll() {
        return projectService.listAdminProjects();
    }

    @GetMapping("/capabilities")
    public ProjectCapabilitiesDto capabilities() {
        return projectService.getCapabilities();
    }

    @GetMapping("/{id}")
    public AdminProjectDto getById(@PathVariable UUID id) {
        return projectService.getAdminProject(id);
    }

    @PostMapping("/dir")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminProjectDto createDir(@Valid @RequestBody CreateDirProjectRequest request) {
        return projectService.createDirProject(request);
    }

    @PostMapping("/git")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminProjectDto createGit(@Valid @RequestBody CreateGitProjectRequest request) {
        return projectService.createGitProject(request);
    }

    @PostMapping(value = "/zip", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AdminProjectDto createZip(
            @RequestParam("name") String name,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "llmConfigId", required = false) UUID llmConfigId,
            @RequestParam(value = "systemPrompt", required = false) String systemPrompt,
            @RequestParam(value = "citationVisibility", required = false) String citationVisibility,
            @RequestParam(value = "agentMaxIterations", required = false) Integer agentMaxIterations,
            @RequestParam(value = "knowledgeNotes", required = false) String knowledgeNotes,
            @RequestPart("file") MultipartFile file
    ) {
        return projectService.createZipProject(
                name, description, llmConfigId, systemPrompt, citationVisibility,
                agentMaxIterations, knowledgeNotes, file
        );
    }

    @PutMapping("/{id}")
    public AdminProjectDto update(@PathVariable UUID id, @Valid @RequestBody UpdateProjectRequest request) {
        return projectService.updateProject(id, request);
    }

    @PostMapping("/{id}/refresh")
    public AdminProjectDto refresh(@PathVariable UUID id) {
        return projectService.refreshProject(id);
    }

    @PostMapping("/{id}/webhook-secret")
    public WebhookSecretResponse manageWebhookSecret(
            @PathVariable UUID id,
            @RequestParam(value = "clear", defaultValue = "false") boolean clear
    ) {
        return projectService.rotateOrClearWebhookSecret(id, clear);
    }

    @PostMapping(value = "/{id}/refresh-zip", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AdminProjectDto refreshZip(
            @PathVariable UUID id,
            @RequestPart("file") MultipartFile file
    ) {
        return projectService.refreshZipProject(id, file);
    }

    @PostMapping("/generate-prompts-draft")
    public GenerateProjectPromptsResponse generatePromptsDraft(
            @Valid @RequestBody GenerateProjectPromptsRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return promptGeneratorService.generateForDraft(request, operator != null ? operator.id() : null);
    }

    @PostMapping("/{id}/generate-prompts")
    public GenerateProjectPromptsResponse generatePromptsForProject(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) GenerateProjectPromptsRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return promptGeneratorService.generateForProject(id, request, operator != null ? operator.id() : null);
    }

    @DeleteMapping("/{id}")
    public Map<String, String> delete(@PathVariable UUID id) {
        projectService.softDelete(id);
        return Map.of("message", "工程已删除");
    }
}
