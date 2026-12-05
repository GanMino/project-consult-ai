package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.auth.JwtService;
import com.consultai.auth.SysUser;
import com.consultai.auth.UserRepository;
import com.consultai.common.AppException;
import org.springframework.http.HttpStatus;
import com.consultai.common.GlobalExceptionHandler;
import com.consultai.config.AppProperties;
import com.consultai.config.SecurityConfig;
import com.consultai.crypto.SecretCryptoService;
import com.consultai.llm.ChatModelFactory;
import com.consultai.llm.LlmConfigEntity;
import com.consultai.llm.LlmConfigService;
import com.consultai.project.ProjectEntity;
import com.consultai.project.ProjectPathSandbox;
import com.consultai.project.ProjectRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ConsultController.class, ProjectFileController.class})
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
class ConsultStreamAndControllersTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private ConsultService consultService;

    @Test
    void accepts100MiBAttachmentAndRejectsOneExtraByte() throws Exception {
        UUID conversation = UUID.randomUUID();
        SysUser user = new SysUser(UUID.randomUUID(), "alice", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now());
        when(userRepository.findById(user.id())).thenReturn(Optional.of(user));
        String token = jwtService.issueToken(user);
        var metadata = new MockMultipartFile("request", "blob", "application/json",
                "{\"question\":\"read\"}".getBytes(StandardCharsets.UTF_8));
        int limit = 100 * 1024 * 1024;
        var data = new byte[limit];
        java.util.Arrays.fill(data, (byte) 'x');
        var file = new MockMultipartFile("files", "运行.log", "text/plain", data);
        mockMvc.perform(multipart("/api/conversations/{id}/ask", conversation).file(metadata).file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        Mockito.verify(consultService).askStream(any(), eq(conversation), eq("read"), eq(false),
                Mockito.<List<ChatAttachment>>argThat(files -> files.size() == 1
                        && files.getFirst().info().name().equals("运行.log") && files.getFirst().data().length == limit), any());

        var tooLarge = new MockMultipartFile("files", "over.log", "text/plain", new byte[limit + 1]);
        mockMvc.perform(multipart("/api/conversations/{id}/ask", conversation).file(metadata).file(tooLarge)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ATTACHMENT"));
    }

    @Test
    void enforcesOwnership404AndDeletedProjectReadOnlyAndConflict409ViaHttp() throws Exception {
        UUID userId = UUID.randomUUID();
        SysUser user = new SysUser(userId, "alice", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        String token = jwtService.issueToken(user);

        UUID otherConv = UUID.randomUUID();
        when(consultService.listMessages(any(AuthenticatedUser.class), eq(otherConv)))
                .thenThrow(AppException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));

        mockMvc.perform(get("/api/conversations/" + otherConv + "/messages")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));

        UUID deletedProjectId = UUID.randomUUID();
        when(consultService.readProjectFile(any(AuthenticatedUser.class), eq(deletedProjectId), eq("src/App.java"), eq(1), eq(50)))
                .thenThrow(AppException.badRequest("PROJECT_DELETED", "工程已被管理员移除，历史会话仅限只读浏览"));

        mockMvc.perform(get("/api/projects/" + deletedProjectId + "/file")
                        .param("path", "src/App.java")
                        .param("startLine", "1")
                        .param("endLine", "50")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROJECT_DELETED"));

        UUID adminOnlyProjectId = UUID.randomUUID();
        when(consultService.readProjectFile(any(AuthenticatedUser.class), eq(adminOnlyProjectId), eq("src/App.java"), any(), any()))
                .thenThrow(AppException.forbidden("CODE_LOCATION_FORBIDDEN", "当前工程仅允许管理员查看代码位置"));

        mockMvc.perform(get("/api/projects/" + adminOnlyProjectId + "/file")
                        .param("path", "src/App.java")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CODE_LOCATION_FORBIDDEN"));

        UUID busyConv = UUID.randomUUID();
        when(consultService.askStream(any(AuthenticatedUser.class), eq(busyConv), any(), eq(false), any(), any()))
                .thenThrow(AppException.conflict("CONVERSATION_BUSY", "当前会话正在生成回答"));

        mockMvc.perform(post("/api/conversations/" + busyConv + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"question\":\"hello\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONVERSATION_BUSY"));

        String attachmentError = "oa.log：无法识别文本编码，请将文件另存为 UTF-8 后重试";
        when(consultService.askStream(any(), eq(busyConv), any(), eq(false), any(), any()))
                .thenThrow(AppException.badRequest("INVALID_ATTACHMENT", attachmentError));
        mockMvc.perform(post("/api/conversations/" + busyConv + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"question\":\"分析报错\",\"attachments\":[{\"name\":\"oa.log\",\"data\":\"/w==\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ATTACHMENT"))
                .andExpect(jsonPath("$.message").value(attachmentError));

        when(consultService.renameConversation(any(AuthenticatedUser.class), eq(busyConv), eq("核心鉴权排查")))
                .thenReturn(new ConversationDto(
                        busyConv, UUID.randomUUID(), "Demo", false, false, "核心鉴权排查", OffsetDateTime.now(ZoneOffset.UTC)
                ));
        mockMvc.perform(patch("/api/conversations/" + busyConv)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"核心鉴权排查\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("核心鉴权排查"));

        mockMvc.perform(patch("/api/conversations/" + busyConv)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void serviceAcquiresConcurrencyLockAndCancelReleasesItIdempotently(@TempDir Path repoRoot) throws Exception {
        Files.writeString(repoRoot.resolve("Main.java"), "class Main {}");

        ConversationRepository convRepo = mock(ConversationRepository.class);
        MessageRepository msgRepo = mock(MessageRepository.class);
        ProjectRepository projRepo = mock(ProjectRepository.class);
        LlmConfigService llmService = mock(LlmConfigService.class);
        ChatModelFactory modelFactory = mock(ChatModelFactory.class);
        ConsultAgentEngine agentEngine = mock(ConsultAgentEngine.class);
        String keyB64 = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        SecretCryptoService crypto = new SecretCryptoService(keyB64);

        var executor = Executors.newSingleThreadExecutor();
        try {
            ConsultService service = new ConsultService(
                    convRepo, msgRepo, projRepo, llmService, crypto, modelFactory,
                    agentEngine, new CodeToolExecutor(new ProjectPathSandbox(), new ObjectMapper()), executor
            );

            UUID userId = UUID.randomUUID();
            AuthenticatedUser regularUser = new AuthenticatedUser(userId, "alice", "USER", "ACTIVE", 1);
            AuthenticatedUser adminUser = new AuthenticatedUser(UUID.randomUUID(), "admin", "ADMIN", "ACTIVE", 1);
            UUID projectId = UUID.randomUUID();
            UUID convId = UUID.randomUUID();

            ConversationEntity conv = new ConversationEntity(
                    convId, userId, projectId, "Demo", false, ProjectEntity.CITATION_ADMIN_ONLY, "新会话", OffsetDateTime.now(ZoneOffset.UTC)
            );
            ProjectEntity readyProj = new ProjectEntity(
                    projectId, "Demo", null, "ZIP", "demo.zip", null, true,
                    repoRoot.toString(), null, "READY", null, "READY", "ok", null,
                    null, "使用业务口吻作答", ProjectEntity.CITATION_ADMIN_ONLY,
                    null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC), null, Map.of()
            );
            LlmConfigEntity cfg = new LlmConfigEntity(
                    UUID.randomUUID(), "Default", "openai", "https://mock.local/v1",
                    crypto.encrypt("sk-12345678"), "gpt-4o", 0.2, 1024, true, true, OffsetDateTime.now(ZoneOffset.UTC)
            );

            when(convRepo.findByIdAndUser(convId, userId)).thenReturn(Optional.of(conv));
            when(projRepo.findByIdIncludingDeleted(projectId)).thenReturn(Optional.of(readyProj));
            when(llmService.resolveActiveConfigForProject(null)).thenReturn(cfg);
            when(msgRepo.findByConversationId(convId)).thenReturn(List.of());

            // Admin can preview files on ADMIN_ONLY project, while USER gets 403 CODE_LOCATION_FORBIDDEN
            assertThat(service.readProjectFile(adminUser, projectId, "Main.java", 1, 10).path()).isEqualTo("Main.java");
            assertThatThrownBy(() -> service.readProjectFile(regularUser, projectId, "Main.java", 1, 10))
                    .isInstanceOf(AppException.class)
                    .extracting("code")
                    .isEqualTo("CODE_LOCATION_FORBIDDEN");

            // listMessages sanitizes file paths and strips citations for USER under ADMIN_ONLY
            when(msgRepo.findByConversationId(convId)).thenReturn(List.of(
                    new MessageEntity(
                            UUID.randomUUID(), convId, "assistant", "总结内容",
                            List.of(new ToolTraceItem(1, "read_file", "path=\"src/Secret.java\" (1-20)", "done", "1-20/20")),
                            List.of(new FileCitation("src/Secret.java", 1, 20)),
                            OffsetDateTime.now(ZoneOffset.UTC)
                    )
            ));
            List<MessageDto> userMessages = service.listMessages(regularUser, convId);
            assertThat(userMessages.getFirst().citations()).isEmpty();
            assertThat(userMessages.getFirst().toolTrace().getFirst().argsSummary()).doesNotContain("Secret.java");
            assertThat(userMessages.getFirst().toolTrace().getFirst().resultSummary()).doesNotContain("1-20");

            when(msgRepo.findByConversationId(convId)).thenReturn(List.of());

            CountDownLatch startedLatch = new CountDownLatch(1);
            CountDownLatch releaseLatch = new CountDownLatch(1);
            StreamingChatModel dummyModel = new StreamingChatModel() {
                @Override
                public void chat(ChatRequest r, StreamingChatResponseHandler h) {
                    h.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("ok")).build());
                }
            };
            when(modelFactory.createStreamingChatModel(eq(cfg), eq("sk-12345678"), any())).thenReturn(dummyModel);
            when(agentEngine.run(any(), any(), any(), any(), any(), any(), eq(false), any(), any(), any(), any(), any()))
                    .thenAnswer(inv -> {
                        var events = inv.<ConsultAgentEngine.AgentEventListener>getArgument(11);
                        events.onProgress(2, 25);
                        events.onToolEvent(new ToolTraceItem(1, "read_file", "private-path", "running", null));
                        events.onDelta("已读取");
                        startedLatch.countDown();
                        releaseLatch.await(5, TimeUnit.SECONDS);
                        return new ConsultAgentEngine.AgentRunResult("", List.of(), List.of(), true);
                    });

            service.askStream(regularUser, convId, "首条提问自动生成标题验证", false, null, null);
            assertThat(startedLatch.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(service.isStreamLocked(convId)).isTrue();

            assertThatThrownBy(() -> service.askStream(regularUser, convId, "并发提问", false, null, null))
                    .isInstanceOf(AppException.class)
                    .extracting("code")
                    .isEqualTo("CONVERSATION_BUSY");

            assertThat(service.cancelStream(userId, convId)).isTrue();
            assertThat(service.isStreamLocked(convId)).isTrue(); // lock is held until the stopped worker persists its answer
            var snapshot = service.currentRun(regularUser, convId);
            assertThat(snapshot.active()).isTrue();
            assertThat(snapshot.round()).isEqualTo(2);
            assertThat(snapshot.content()).isEqualTo("已读取");
            assertThat(snapshot.toolTrace().getFirst().argsSummary()).doesNotContain("private-path");
            // Second cancel is safe/idempotent
            assertThat(service.cancelStream(userId, convId)).isFalse();
            releaseLatch.countDown();

            Mockito.verify(convRepo).updateTitle(convId, "首条提问自动生成标题验证");
            service.shutdownScheduler();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void enforcesMemberProjectRbacAndDailyAskQuota(@TempDir Path repoRoot) throws Exception {
        Files.writeString(repoRoot.resolve("App.java"), "class App {}");

        ConversationRepository convRepo = mock(ConversationRepository.class);
        MessageRepository msgRepo = mock(MessageRepository.class);
        ProjectRepository projRepo = mock(ProjectRepository.class);
        LlmConfigService llmService = mock(LlmConfigService.class);
        ChatModelFactory modelFactory = mock(ChatModelFactory.class);
        ConsultAgentEngine agentEngine = mock(ConsultAgentEngine.class);
        UserRepository consultUserRepo = mock(UserRepository.class);
        String keyB64 = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        SecretCryptoService crypto = new SecretCryptoService(keyB64);

        var executor = Executors.newSingleThreadExecutor();
        try {
            ConsultService service = new ConsultService(
                    convRepo, msgRepo, projRepo, llmService, crypto, modelFactory,
                    agentEngine, new CodeToolExecutor(new ProjectPathSandbox(), new ObjectMapper()),
                    executor, consultUserRepo
            );

            UUID memberId = UUID.randomUUID();
            UUID outsiderId = UUID.randomUUID();
            AuthenticatedUser memberUser = new AuthenticatedUser(memberId, "member", "USER", "ACTIVE", 1);
            AuthenticatedUser outsiderUser = new AuthenticatedUser(outsiderId, "outsider", "USER", "ACTIVE", 1);
            AuthenticatedUser adminUser = new AuthenticatedUser(UUID.randomUUID(), "admin", "ADMIN", "ACTIVE", 1);

            UUID restrictedProjectId = UUID.randomUUID();
            ProjectEntity restrictedProj = new ProjectEntity(
                    restrictedProjectId, "SecretRepo", null, "ZIP", "secret.zip", null, true,
                    repoRoot.toString(), null, "READY", null, "READY", "ok", null,
                    null, null, ProjectEntity.CITATION_ALL,
                    null, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC),
                    null, Map.of(), null, List.of(), ProjectEntity.ACCESS_MEMBERS, null
            );
            when(projRepo.findByIdIncludingDeleted(restrictedProjectId)).thenReturn(Optional.of(restrictedProj));
            when(projRepo.isMember(restrictedProjectId, outsiderId)).thenReturn(false);
            when(projRepo.isMember(restrictedProjectId, memberId)).thenReturn(true);

            // Non-member USER is denied conversation creation & file preview
            assertThatThrownBy(() -> service.createConversation(outsiderUser, new CreateConversationRequest(restrictedProjectId, "test")))
                    .isInstanceOf(AppException.class)
                    .extracting("status", "code")
                    .containsExactly(HttpStatus.FORBIDDEN, "PROJECT_ACCESS_DENIED");
            assertThatThrownBy(() -> service.readProjectFile(outsiderUser, restrictedProjectId, "App.java", 1, 5))
                    .isInstanceOf(AppException.class)
                    .extracting("code")
                    .isEqualTo("PROJECT_ACCESS_DENIED");

            // Authorized member and ADMIN can create conversation / preview file
            assertThat(service.createConversation(memberUser, new CreateConversationRequest(restrictedProjectId, "ok")).projectId())
                    .isEqualTo(restrictedProjectId);
            assertThat(service.readProjectFile(adminUser, restrictedProjectId, "App.java", 1, 5).path())
                    .isEqualTo("App.java");

            // Daily ask quota enforcement
            UUID convId = UUID.randomUUID();
            ConversationEntity conv = new ConversationEntity(
                    convId, memberId, restrictedProjectId, "SecretRepo", false,
                    ProjectEntity.CITATION_ALL, "新会话", OffsetDateTime.now(ZoneOffset.UTC)
            );
            when(convRepo.findByIdAndUser(convId, memberId)).thenReturn(Optional.of(conv));
            when(consultUserRepo.findById(memberId)).thenReturn(Optional.of(new SysUser(
                    memberId, "member", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC), 2
            )));
            when(msgRepo.countTodayUserQuestions(memberId)).thenReturn(2L);

            assertThatThrownBy(() -> service.askStream(memberUser, convId, "超出今日配额测试", false, null, null))
                    .isInstanceOf(AppException.class)
                    .extracting("status", "code")
                    .containsExactly(HttpStatus.TOO_MANY_REQUESTS, "DAILY_QUOTA_EXCEEDED");

            service.shutdownScheduler();
        } finally {
            executor.shutdownNow();
        }
    }
}
