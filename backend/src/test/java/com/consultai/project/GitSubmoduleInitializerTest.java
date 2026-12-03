package com.consultai.project;

import com.consultai.common.AppException;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitSubmoduleInitializerTest {

    @Test
    void validatesHttpUrlsResolvesRelativeUrlsAndIsolatesCredentialsByOrigin() {
        assertThat(GitUrlValidator.validateHttpGitUrl("https://git.example.com/org/app.git").getHost())
                .isEqualTo("git.example.com");
        assertThatThrownBy(() -> GitUrlValidator.validateHttpGitUrl("file:///etc/passwd"))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_GIT_URL");
        assertThatThrownBy(() -> GitUrlValidator.validateHttpGitUrl("git@github.com:org/app.git"))
                .isInstanceOf(AppException.class);

        URI parent = URI.create("https://git.internal:8443/team/main-app.git");
        assertThat(GitUrlValidator.resolveSubmoduleUrl(parent, "../shared-lib.git"))
                .isEqualTo("https://git.internal:8443/team/shared-lib.git");
        assertThat(GitUrlValidator.isSameOrigin(parent, URI.create("https://git.internal:8443/team/shared-lib.git")))
                .isTrue();
        assertThat(GitUrlValidator.isSameOrigin(parent, URI.create("https://github.com/other/lib.git")))
                .isFalse();
        assertThat(GitUrlValidator.isSameOrigin(parent, URI.create("http://git.internal:8443/team/lib.git")))
                .isFalse();
    }

    @Test
    void resolvesRelativeAndThirdPartySubmodulesRecursivelyAndIsolatesCredentials(@TempDir Path repoDir) throws Exception {
        Files.writeString(repoDir.resolve(".gitmodules"), """
                [submodule "libs/internal"]
                    path = libs/internal
                    url = ../internal-lib.git
                [submodule "vendor/public"]
                    path = vendor/public
                    url = https://github.com/vendor/public-lib.git
                """);

        Map<String, CredentialsProvider> capturedCreds = new HashMap<>();
        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, name, path, resolvedUrl, creds) -> {
            capturedCreds.put(path, creds);
            Path target = dir.resolve(path);
            Files.createDirectories(target);
            if ("libs/internal".equals(path)) {
                Files.writeString(target.resolve(".gitmodules"), """
                        [submodule "nested/core"]
                            path = nested/core
                            url = ./core.git
                        """);
            }
        });

        CredentialsProvider parentCreds = new UsernamePasswordCredentialsProvider("ci", "token-secret");
        SubmoduleSyncReport report = initializer.syncAndUpdateSubmodules(
                repoDir,
                URI.create("https://git.internal/org/main.git"),
                parentCreds,
                "token-secret"
        );

        assertThat(report.warnings()).isEmpty();
        assertThat(report.items()).hasSize(3);
        assertThat(capturedCreds.get("libs/internal")).isSameAs(parentCreds);
        assertThat(capturedCreds.get("nested/core")).isSameAs(parentCreds);
        assertThat(capturedCreds.get("vendor/public")).isNull();
    }

    @Test
    void throwsSecurityExceptionOnFileProtocolOrTraversalSubmodule(@TempDir Path repoDir) throws Exception {
        Files.writeString(repoDir.resolve(".gitmodules"), """
                [submodule "evil"]
                    path = libs/evil
                    url = file:///etc/passwd
                """);
        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((d, n, p, u, c) -> {});

        assertThatThrownBy(() -> initializer.syncAndUpdateSubmodules(
                repoDir, URI.create("https://git.internal/org/main.git"), null
        )).isInstanceOf(SubmoduleSecurityException.class);

        Files.writeString(repoDir.resolve(".gitmodules"), """
                [submodule "escape"]
                    path = ../../outside
                    url = https://git.internal/org/lib.git
                """);
        assertThatThrownBy(() -> initializer.syncAndUpdateSubmodules(
                repoDir, URI.create("https://git.internal/org/main.git"), null
        )).isInstanceOf(SubmoduleSecurityException.class);
    }

    @Test
    void skipsSshAndRecordsSanitizedWarningOnIndividualFetchFailure(@TempDir Path repoDir) throws Exception {
        Files.writeString(repoDir.resolve(".gitmodules"), """
                [submodule "ssh-sub"]
                    path = libs/ssh-sub
                    url = git@github.com:org/private.git
                [submodule "broken"]
                    path = libs/broken
                    url = https://git.internal/org/broken.git
                [submodule "ok"]
                    path = libs/ok
                    url = https://git.internal/org/ok.git
                """);

        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, name, path, url, creds) -> {
            if ("libs/broken".equals(path)) {
                throw new IllegalStateException("403 Forbidden with token my-top-secret-token");
            }
            Files.createDirectories(dir.resolve(path));
        });

        SubmoduleSyncReport report = initializer.syncAndUpdateSubmodules(
                repoDir,
                URI.create("https://git.internal/org/main.git"),
                new UsernamePasswordCredentialsProvider("u", "my-top-secret-token"),
                "my-top-secret-token"
        );

        assertThat(report.items()).hasSize(3);
        assertThat(report.items()).anySatisfy(item -> {
            if ("libs/ssh-sub".equals(item.path())) {
                assertThat(item.status()).isEqualTo("SKIPPED");
            }
        });
        assertThat(report.items()).anySatisfy(item -> {
            if ("libs/broken".equals(item.path())) {
                assertThat(item.status()).isEqualTo("FAILED");
                assertThat(item.message()).doesNotContain("my-top-secret-token").contains("[REDACTED]");
            }
        });
        assertThat(report.items()).anySatisfy(item -> {
            if ("libs/ok".equals(item.path())) {
                assertThat(item.status()).isEqualTo("OK");
            }
        });
        assertThat(report.warnings()).hasSize(2);
    }

    @Test
    void enforcesMaxDepth3(@TempDir Path repoDir) throws Exception {
        Files.writeString(repoDir.resolve(".gitmodules"), """
                [submodule "l1"]
                    path = l1
                    url = https://git.internal/org/l1.git
                """);

        AtomicInteger level = new AtomicInteger(1);
        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, name, path, url, creds) -> {
            Path target = dir.resolve(path);
            Files.createDirectories(target);
            int cur = level.getAndIncrement();
            Files.writeString(target.resolve(".gitmodules"), """
                    [submodule "next"]
                        path = next
                        url = https://git.internal/org/next%d.git
                    """.formatted(cur));
        });

        assertThatThrownBy(() -> initializer.syncAndUpdateSubmodules(
                repoDir, URI.create("https://git.internal/org/main.git"), null
        )).isInstanceOf(SubmoduleSecurityException.class)
                .hasMessageContaining("递归深度");
    }
}
