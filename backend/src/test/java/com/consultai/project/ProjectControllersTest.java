package com.consultai.project;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.auth.JwtService;
import com.consultai.auth.SysUser;
import com.consultai.auth.UserRepository;
import com.consultai.common.AppException;
import com.consultai.common.GlobalExceptionHandler;
import com.consultai.config.AppProperties;
import com.consultai.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AdminProjectController.class, UserProjectController.class})
@EnableConfigurationProperties(AppProperties.class)
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class
})
@TestPropertySource(properties = {
        "app.jwt-secret=0123456789abcdef0123456789abcdef0123456789abcdef",
        "app.jwt-ttl=1h"
})
class ProjectControllersTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private ProjectService projectService;

    @MockitoBean
    private ProjectPromptGeneratorService promptGeneratorService;

    @Test
    void userGets403OnAdminProjectEndpointsAndOnlySafeFieldsOnUserList() throws Exception {
        UUID userId = UUID.randomUUID();
        SysUser user = new SysUser(userId, "dev", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        String userToken = jwtService.issueToken(user);

        mockMvc.perform(get("/api/admin/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/admin/projects/generate-prompts-draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftName\":\"Demo\"}"))
                .andExpect(status().isForbidden());

        UUID projectId = UUID.randomUUID();
        when(projectService.listReadyUserProjects(any(AuthenticatedUser.class))).thenReturn(List.of(
                new UserProjectDto(
                        projectId, "Demo App", "Java service", "READY", false,
                        OffsetDateTime.now(ZoneOffset.UTC),
                        List.of(new QuickPromptItem("鉴权流程", "说明登录鉴权过程"))
                )
        ));

        mockMvc.perform(get("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(projectId.toString()))
                .andExpect(jsonPath("$[0].name").value("Demo App"))
                .andExpect(jsonPath("$[0].canViewCode").value(false))
                .andExpect(jsonPath("$[0].quickPrompts[0].title").value("鉴权流程"))
                .andExpect(content().string(not(containsString("rootPath"))))
                .andExpect(content().string(not(containsString("sourceRef"))))
                .andExpect(content().string(not(containsString("systemPrompt"))))
                .andExpect(content().string(not(containsString("knowledgeNotes"))))
                .andExpect(content().string(not(containsString("gitCredential"))));
    }

    @Test
    void adminGetsCapabilitiesAndValidationErrors() throws Exception {
        UUID adminId = UUID.randomUUID();
        SysUser admin = new SysUser(adminId, "admin", "hash", "ADMIN", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        String adminToken = jwtService.issueToken(admin);

        when(projectService.getCapabilities()).thenReturn(new ProjectCapabilitiesDto(false, 200, 25));
        when(projectService.createGitProject(any()))
                .thenThrow(AppException.badRequest("INVALID_GIT_URL", "仅支持 http:// 或 https:// 协议的 Git 地址"));

        mockMvc.perform(get("/api/admin/projects/capabilities")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hostDirEnabled").value(false))
                .andExpect(jsonPath("$.maxUploadSizeMb").value(200));

        mockMvc.perform(post("/api/admin/projects/git")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"bad\",\"gitUrl\":\"file:///etc/passwd\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_GIT_URL"));

        UUID projectId = UUID.randomUUID();
        when(promptGeneratorService.generateForProject(eq(projectId), any(), eq(adminId)))
                .thenReturn(new GenerateProjectPromptsResponse(
                        "先给业务结论", "## 模块", List.of(new QuickPromptItem("鉴权", "梳理鉴权流程")), "gpt-4o", 420L
                ));
        when(promptGeneratorService.generateForDraft(any(), eq(adminId)))
                .thenReturn(new GenerateProjectPromptsResponse(
                        "草稿全局 Prompt", null, List.of(), "gpt-4o", 310L
                ));

        mockMvc.perform(post("/api/admin/projects/" + projectId + "/generate-prompts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targets\":[\"SYSTEM_PROMPT\"],\"preset\":\"BUSINESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemPrompt").value("先给业务结论"))
                .andExpect(jsonPath("$.modelName").value("gpt-4o"));

        mockMvc.perform(post("/api/admin/projects/generate-prompts-draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftName\":\"Demo\",\"targets\":[\"SYSTEM_PROMPT\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemPrompt").value("草稿全局 Prompt"));
    }
}
