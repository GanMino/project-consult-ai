package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class ConversationSearchTest {
    @Container static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine")
            .withNetwork(org.testcontainers.containers.Network.SHARED);
    static JdbcClient jdbc;
    static ConversationSearchController controller;
    static final UUID user = UUID.randomUUID();
    static final AuthenticatedUser principal = new AuthenticatedUser(user, "a", "USER", "ACTIVE", 1);

    @BeforeAll static void setup() {
        var ds = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = JdbcClient.create(ds);
        controller = new ConversationSearchController(new ConversationSearchRepository(jdbc));
        jdbc.sql("insert into sys_user (id,username,password_hash,role) values (?,'a','x','USER')")
                .param(user).update();
    }

    UUID project() {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into project(id,name,source_type,status) values(?,?,'DIR','READY')")
                .param(id).param(id.toString()).update();
        return id;
    }

    UUID conversation(UUID owner, UUID project, String title) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into conversation(id,user_id,project_id,title) values(?,?,?,?)")
                .param(id).param(owner).param(project).param(title).update();
        return id;
    }

    UUID message(UUID conv, String text) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into message(id,conversation_id,role,content,tool_trace) values(?,?,'assistant',?,'[{\"tool\":\"内部轨迹\"}]')")
                .param(id).param(conv).param(text).update();
        return id;
    }

    @Test void jointScopeIsOwnedByPrimaryProjectAndEachAnswerKeepsItsScope() {
        var primary = project();
        var secondary = project();
        var conv = conversation(user, primary, "联合");
        var messages = new MessageRepository(jdbc, new com.fasterxml.jackson.databind.ObjectMapper());
        var conversations = new ConversationRepository(jdbc);
        messages.insertScopedQuestion(UUID.randomUUID(), conv, "分析", java.util.List.of(), java.util.List.of(secondary));
        var result = new ConsultAgentEngine.AgentRunResult("结果", java.util.List.of(),
                java.util.List.of(new FileCitation("route.java", 1, 2, secondary, "消息中心")), false);
        messages.saveAnswer(UUID.randomUUID(), conv, result, "STOP", "审批系统 v1 ｜ 消息中心 v2", false, java.util.List.of(secondary));
        assertThat(conversations.findByUser(user, secondary)).isEmpty();
        assertThat(conversations.findByUser(user, primary).getFirst().relatedProjectIds()).containsExactly(secondary);
        messages.insertScopedQuestion(UUID.randomUUID(), conv, "仅主工程", java.util.List.of(), java.util.List.of());
        assertThat(conversations.findByIdAndUser(conv, user).orElseThrow().relatedProjectIds()).isEmpty();
        assertThat(messages.findByConversationId(conv)).filteredOn(m -> m.role().equals("assistant"))
                .singleElement().satisfies(m -> {
                    assertThat(m.relatedProjectIds()).containsExactly(secondary);
                    assertThat(m.sourceRevision()).contains("消息中心 v2");
                    assertThat(m.citations()).isEqualTo(result.citations());
                });
    }

    @Test void searchUsesLiteralVisibleTextAndMetadataWithinOwnerAndProject() {
        UUID project = project();
        UUID conv = conversation(user, project, "排他网关");
        message(conv, "beforeSubmit");
        UUID latest = message(conv, "<think>私有思考</think> 使用 $.JTemplate 和 beforeSubmit");
        jdbc.sql("insert into message_attachment(message_id,id,ordinal,name,media_type,data) values(?,?,0,?,'text/plain',?)")
                .param(latest).param(UUID.randomUUID()).param("流程_配置%.json")
                .param("只在附件原文中".getBytes(java.nio.charset.StandardCharsets.UTF_8)).update();
        UUID other = UUID.randomUUID();
        jdbc.sql("insert into sys_user(id,username,password_hash,role) values(?,?,'x','USER')")
                .param(other).param(other.toString()).update();
        conversation(other, project, "$.JTemplate");
        conversation(user, project(), "$.JTemplate");

        assertThat(controller.search(principal, project, "$.JTemplate", null, null).items())
                .singleElement().satisfies(hit -> assertThat(hit.messageId()).isEqualTo(latest));
        assertThat(controller.search(principal, project, "BEFORESUBMIT", null, null).items())
                .singleElement().satisfies(hit -> assertThat(hit.excerpt()).doesNotContain("私有思考"));
        for (String term : new String[]{"%", "_", "流程_配置%.json"}) {
            assertThat(controller.search(principal, project, term, null, null).items())
                    .singleElement().satisfies(hit -> assertThat(hit.field()).isEqualTo("attachment"));
        }
        for (String term : new String[]{"只在附件原文中", "内部轨迹", "私有思考", "  "}) {
            assertThat(controller.search(principal, project, term, null, null).items()).isEmpty();
        }
        jdbc.sql("update project set deleted_at=now() where id=?").param(project).update();
        assertThat(controller.search(principal, project, "排他", null, null).items())
                .singleElement().satisfies(hit -> assertThat(hit.conversation().projectDeleted()).isTrue());
        jdbc.sql("delete from conversation where id=?").param(conv).update();
        assertThat(controller.search(principal, project, "排他", null, null).items()).isEmpty();
    }

    @Test void cursorReturnsDistinctPagesEvenWithTheSameTimestamp() {
        UUID project = project();
        for (int i = 0; i <= ConversationSearchController.PAGE_SIZE; i++) conversation(user, project, "咨询 " + i);
        jdbc.sql("update conversation set created_at='2026-01-01T00:00:00Z' where project_id=?").param(project).update();
        var first = controller.search(principal, project, "咨询", null, null);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.items()).hasSize(ConversationSearchController.PAGE_SIZE);
        var last = first.items().getLast().conversation();
        var second = controller.search(principal, project, "咨询", last.createdAt(), last.id());
        assertThat(second.hasMore()).isFalse();
        assertThat(second.items()).singleElement().isNotIn(first.items());
    }
}
