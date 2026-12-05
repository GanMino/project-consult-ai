package com.consultai.consult;

import java.util.Map;
import com.consultai.auth.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Read-only code citation file preview endpoint guarded by {@link com.consultai.project.ProjectPathSandbox}
 * and per-project citation visibility policy.
 */
@RestController
@RequestMapping("/api/projects")
public class ProjectFileController {

    private final ConsultService consultService;

    public ProjectFileController(ConsultService consultService) {
        this.consultService = consultService;
    }

    @GetMapping("/{id}/vision")
    public Map<String, Object> vision(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        return consultService.projectCapabilities(user, id);
    }

    @GetMapping("/{id}/file")
    public ProjectFileViewDto readProjectFile(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id,
            @RequestParam("path") String path,
            @RequestParam(value = "startLine", required = false) Integer startLine,
            @RequestParam(value = "endLine", required = false) Integer endLine
    ) {
        return consultService.readProjectFile(user, id, path, startLine, endLine);
    }
}
