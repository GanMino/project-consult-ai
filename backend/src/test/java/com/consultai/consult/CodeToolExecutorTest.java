package com.consultai.consult;

import com.consultai.common.AppException;
import com.consultai.project.ProjectPathSandbox;
import com.fasterxml.jackson.databind.ObjectMapper;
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
}
