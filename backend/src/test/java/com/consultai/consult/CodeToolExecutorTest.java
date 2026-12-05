package com.consultai.consult;

import com.consultai.common.AppException;
import com.consultai.project.ProjectPathSandbox;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CodeToolExecutorTest {

    private final ProjectPathSandbox sandbox = new ProjectPathSandbox();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void listDirRespectsDepthAndFiltersNoiseAndSensitiveFiles(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("src/service"));
        Files.writeString(root.resolve("src/service/OrderService.java"), "class OrderService {}");
        Files.createDirectories(root.resolve(".git"));
        Files.writeString(root.resolve(".git/HEAD"), "ref: refs/heads/main");
        Files.createDirectories(root.resolve("node_modules/vue"));
        Files.writeString(root.resolve("node_modules/vue/index.js"), "export {}");
        Files.writeString(root.resolve(".env"), "SECRET=abc");
        Files.writeString(root.resolve("private.pem"), "KEY");

        CodeToolExecutor executor = new CodeToolExecutor(sandbox, objectMapper);
        String out = executor.listDir(root, ".", 3);

        assertThat(out)
                .contains("src/")
                .contains("OrderService.java")
                .doesNotContain(".git")
                .doesNotContain("node_modules")
                .doesNotContain(".env")
                .doesNotContain("private.pem");
    }

    @Test
    void readFileSupportsLineRangesTruncationBinaryProbeAndSandbox(@TempDir Path root) throws Exception {
        String manyLines = IntStream.rangeClosed(1, 450)
                .mapToObj(i -> "line-" + i)
                .collect(Collectors.joining("\n"));
        Files.writeString(root.resolve("Big.txt"), manyLines);
        Files.write(root.resolve("logo.bin"), new byte[]{1, 2, 0, 4});
        Files.writeString(root.resolve(".env"), "API_KEY=1234");

        CodeToolExecutor executor = new CodeToolExecutor(sandbox, objectMapper);

        ProjectFileViewDto firstPage = executor.readFile(root, "Big.txt", 1, null);
        assertThat(firstPage.startLine()).isEqualTo(1);
        assertThat(firstPage.endLine()).isEqualTo(400);
        assertThat(firstPage.totalLines()).isEqualTo(450);
        assertThat(firstPage.truncated()).isTrue();
        assertThat(executor.formatReadFileForTool(firstPage)).contains("1| line-1").contains("400| line-400");

        ProjectFileViewDto binView = executor.readFile(root, "logo.bin", 1, 10);
        assertThat(binView.binary()).isTrue();

        assertThatThrownBy(() -> executor.readFile(root, "../outside.txt", 1, 10))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> executor.readFile(root, ".env", 1, 10))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("SENSITIVE_PATH_BLOCKED");
    }

    @Test
    void searchCodePreventsArgumentInjectionIgnoresSensitiveFilesAndEnforcesTimeout(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("src"));
        Files.writeString(root.resolve("src/AuthFilter.java"), "public class AuthFilter { String role = \"ADMIN\"; }");
        Files.createDirectories(root.resolve("node_modules/pkg"));
        Files.writeString(root.resolve("node_modules/pkg/dep.js"), "AuthFilter");
        Files.writeString(root.resolve(".env"), "TOKEN=AuthFilter");

        CodeToolExecutor executor = new CodeToolExecutor(sandbox, objectMapper);
        String hit = executor.searchCode(root, "AuthFilter", null);

        assertThat(hit)
                .contains("src/AuthFilter.java:1:")
                .doesNotContain("node_modules")
                .doesNotContain(".env");

        // Argument injection probe: --pre=touch must be treated strictly as literal pattern via "--"
        Path marker = root.resolve("pwned.txt");
        String injectedResult = executor.searchCode(root, "--pre=touch " + marker, null);
        assertThat(marker).doesNotExist();
        assertThat(injectedResult).contains("未找到匹配");

        // Timeout enforcement using a fake slow rg script
        Path fakeRg = Files.writeString(root.resolve("slow-rg.sh"), "#!/bin/sh\nsleep 3\n");
        fakeRg.toFile().setExecutable(true);
        CodeToolExecutor fastTimeoutExec = new CodeToolExecutor(sandbox, objectMapper, fakeRg.toString(), 1L);
        String timeoutOut = fastTimeoutExec.searchCode(root, "anything", null);
        assertThat(timeoutOut).contains("超时");
    }

    @Test
    void findFilesMatchesGlobAndRejectsIllegalGlobAndSandboxPaths(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("src/web"));
        Files.writeString(root.resolve("src/web/OrderView.vue"), "<template/>");
        Files.writeString(root.resolve("src/App.java"), "class App {}");
        Files.createDirectories(root.resolve("node_modules/pkg"));
        Files.writeString(root.resolve("node_modules/pkg/IgnoredView.vue"), "<template/>");
        Files.writeString(root.resolve(".env"), "KEY=123");

        CodeToolExecutor executor = new CodeToolExecutor(sandbox, objectMapper);
        String vueFiles = executor.findFiles(root, "*View.vue", null);
        assertThat(vueFiles)
                .contains("src/web/OrderView.vue")
                .doesNotContain("App.java")
                .doesNotContain("node_modules");

        assertThatThrownBy(() -> executor.findFiles(root, "../*.vue", null))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_GLOB");
    }

    @Test
    void gitLogReadsCommitHistoryAndHandlesSubpathAndNonGitRoot(@TempDir Path root) throws Exception {
        CodeToolExecutor executor = new CodeToolExecutor(sandbox, objectMapper);
        Path nonGitDir = Files.createDirectories(root.resolve("plain-zip"));
        assertThat(executor.gitLog(nonGitDir, null, null)).contains("不是 Git 仓库");

        Path repoDir = Files.createDirectories(root.resolve("git-repo"));
        Files.createDirectories(repoDir.resolve("src"));
        Files.writeString(repoDir.resolve("src/A.java"), "class A {}");
        Files.writeString(repoDir.resolve("src/B.java"), "class B {}");
        Files.writeString(repoDir.resolve(".env"), "SECRET=1");

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            git.add().addFilepattern("src/A.java").call();
            git.commit().setAuthor("Alice", "alice@example.com").setCommitter("Alice", "alice@example.com")
                    .setMessage("feat: add A").call();

            git.add().addFilepattern("src/B.java").call();
            git.commit().setAuthor("Bob", "bob@example.com").setCommitter("Bob", "bob@example.com")
                    .setMessage("fix: add B").call();
        }

        String fullLog = executor.gitLog(repoDir, null, 10);
        assertThat(fullLog).contains("fix: add B").contains("feat: add A").contains("Bob").contains("Alice");

        String aOnlyLog = executor.gitLog(repoDir, "src/A.java", 5);
        assertThat(aOnlyLog).contains("feat: add A").doesNotContain("fix: add B");

        assertThatThrownBy(() -> executor.gitLog(repoDir, ".env", 5))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("SENSITIVE_PATH_BLOCKED");
    }
}
