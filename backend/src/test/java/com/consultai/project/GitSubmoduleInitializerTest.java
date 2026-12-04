package com.consultai.project;

import com.consultai.common.AppException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.dircache.DirCacheEditor;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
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
        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, path, branch, resolvedUrl, creds) -> {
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
    void syncsRemoteBranchTipsAtRootRelativePathsAndRestoresParentGitlinks(@TempDir Path temporary) throws Exception {
        URI parentUrl = URI.create("https://git.example.org/main.git");
        String childUrl = "https://git.example.org/child.git";
        String nestedUrl = "https://git.example.org/core.git";
        Path project = temporary.resolve("main");
        Path childSource = temporary.resolve("child-source");
        Path coreSource = temporary.resolve("core-source");
        Map<String, Path> fixtureRemotes = Map.of(childUrl, childSource, nestedUrl, coreSource);
        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, path, branch, url, credentials) ->
                GitSubmoduleInitializer.defaultSyncAndUpdate(dir, path, branch, fixtureRemotes.get(url).toUri().toString(), credentials));

        try (Git core = Git.init().setInitialBranch("master").setDirectory(coreSource.toFile()).call();
             Git child = Git.init().setInitialBranch("master").setDirectory(childSource.toFile()).call();
             Git main = Git.init().setInitialBranch("master").setDirectory(project.toFile()).call()) {
            ObjectId corePinned = commitText(core, "revision.txt", "core-pinned");
            core.checkout().setCreateBranch(true).setName("topic/core").call();
            ObjectId coreTip = commitText(core, "revision.txt", "core-branch");

            ObjectId childPinned = commitGitlink(child, "nested/core", nestedUrl, corePinned);
            child.checkout().setCreateBranch(true).setName("release/2.x").call();
            ObjectId childTip = commitText(child, "revision.txt", "child-branch");
            ObjectId parentHead = commitGitlink(main, "libs/child", childUrl, childPinned);

            var branches = Map.of("libs/child", "release/2.x", "libs/child/nested/core", "topic/core");
            Path childDir = project.resolve("libs/child");
            Path coreDir = childDir.resolve("nested/core");
            var report = initializer.syncAndUpdateSubmodules(project, parentUrl, null, branches);
            assertThat(report.warnings()).isEmpty();
            assertThat(report.items()).extracting(SubmoduleStatusItem::path)
                    .containsExactly("libs/child", "libs/child/nested/core");
            assertThat(headAt(childDir)).isEqualTo(childTip);
            assertThat(headAt(coreDir)).isEqualTo(coreTip);

            ObjectId newer = commitText(child, "revision.txt", "newer");
            initializer.syncAndUpdateSubmodules(project, parentUrl, null, branches);
            assertThat(headAt(childDir)).isEqualTo(newer);
            assertThat(headAt(project)).isEqualTo(parentHead);
            assertThat(main.getRepository().getBranch()).isEqualTo("master");

            child.checkout().setCreateBranch(true).setName("no-nested").call();
            child.rm().addFilepattern("nested/core").setCached(true).call();
            commitText(child, ".gitmodules", "");
            Files.createDirectories(childSource.resolve("nested/core"));
            commitText(child, "nested/core/ordinary.txt", "ordinary directory");
            initializer.syncAndUpdateSubmodules(project, parentUrl, null, Map.of("libs/child", "no-nested"));
            assertThat(coreDir.resolve("revision.txt")).doesNotExist();
            assertThat(Files.readString(coreDir.resolve("ordinary.txt"))).isEqualTo("ordinary directory");

            child.rm().addFilepattern("nested/core/ordinary.txt").call();
            Files.createDirectories(childSource.resolve("nested"));
            commitText(child, "nested/core", "ordinary file");
            initializer.syncAndUpdateSubmodules(project, parentUrl, null, branches);
            initializer.syncAndUpdateSubmodules(project, parentUrl, null, Map.of("libs/child", "no-nested"));
            assertThat(Files.readString(coreDir)).isEqualTo("ordinary file");

            assertThatThrownBy(() -> initializer.syncAndUpdateSubmodules(project, parentUrl, null,
                    Map.of("libs/child", "no-longer-exists")))
                    .hasMessageContaining("libs/child").hasMessageContaining("no-longer-exists");
            assertThatThrownBy(() -> initializer.syncAndUpdateSubmodules(project, parentUrl, null,
                    Map.of("unknown/path", "topic")))
                    .hasMessageContaining("unknown/path");

            assertThat(initializer.syncAndUpdateSubmodules(project, parentUrl, null, Map.of()).warnings()).isEmpty();
            assertThat(headAt(childDir)).isEqualTo(childPinned);
            assertThat(headAt(coreDir)).isEqualTo(corePinned);
        }
    }

    private static ObjectId headAt(Path worktree) throws Exception {
        try (Git git = Git.open(worktree.toFile())) {
            return git.getRepository().resolve("HEAD");
        }
    }

    private static ObjectId commitText(Git git, String path, String content) throws Exception {
        Files.writeString(git.getRepository().getWorkTree().toPath().resolve(path), content);
        git.add().addFilepattern(path).call();
        return git.commit().setAuthor("Test", "test@example.org").setCommitter("Test", "test@example.org")
                .setMessage(content).call().getId();
    }

    private static ObjectId commitGitlink(Git git, String path, String url, ObjectId target) throws Exception {
        var cache = git.getRepository().lockDirCache();
        var editor = cache.editor();
        editor.add(new DirCacheEditor.PathEdit(path) {
            @Override
            public void apply(DirCacheEntry entry) {
                entry.setFileMode(FileMode.GITLINK);
                entry.setObjectId(target);
            }
        });
        editor.commit();
        return commitText(git, ".gitmodules", "[submodule \"library\"]\n    path = " + path + "\n    url = " + url + "\n");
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

        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, path, branch, url, creds) -> {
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
        GitSubmoduleInitializer initializer = new GitSubmoduleInitializer((dir, path, branch, url, creds) -> {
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
