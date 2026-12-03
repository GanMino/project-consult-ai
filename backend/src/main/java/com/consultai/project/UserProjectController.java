package com.consultai.project;

import com.consultai.auth.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Authenticated user endpoint listing ready projects without internal paths or credentials.
 */
@RestController
@RequestMapping("/api/projects")
public class UserProjectController {

    private final ProjectService projectService;

    public UserProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @GetMapping
    public List<UserProjectDto> listReadyProjects(@AuthenticationPrincipal AuthenticatedUser user) {
        return projectService.listReadyUserProjects(user != null ? user.role() : "USER");
    }
}
