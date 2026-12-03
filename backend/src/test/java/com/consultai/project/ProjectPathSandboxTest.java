package com.consultai.project;

import com.consultai.common.AppException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectPathSandboxTest {

    private final ProjectPathSandbox sandbox = new ProjectPathSandbox();

    @Test
    void resolvesValidFilesAndDirsWithinProjectRoot(@TempDir Path root) throws Exception {
        Path srcDir = Files.createDirectories(root.resolve("src/main"));
        Path javaFile = Files.writeString(srcDir.resolve("App.java"), "class App {}\n");

        assertThat(sandbox.resolveFileOrDir(root, "src/main/App.java")).isEqualTo(javaFile.toRealPath());
        assertThat(sandbox.resolveFileOrDir(root, ".")).isEqualTo(root.toRealPath());
    }

    @Test
    void rejectsTraversalAbsolutePathsAndNulBytes(@TempDir Path root) {
        assertThatThrownBy(() -> sandbox.resolveFileOrDir(root, "../etc/passwd"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> sandbox.resolveFileOrDir(root, "/etc/passwd"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> sandbox.resolveFileOrDir(root, "C:\\Windows\\win.ini"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> sandbox.resolveFileOrDir(root, "src\0/App.java"))
                .isInstanceOf(AppException.class);
    }

    @Test
    void blocksSymlinkEscapingProjectRoot(@TempDir Path workspace) throws Exception {
        Path projectRoot = Files.createDirectories(workspace.resolve("repo"));
        Path secretOutside = Files.writeString(workspace.resolve("outside-secret.txt"), "top-secret");
        Files.createSymbolicLink(projectRoot.resolve("leak.txt"), secretOutside);

        assertThatThrownBy(() -> sandbox.resolveFileOrDir(projectRoot, "leak.txt"))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("SYMLINK_ESCAPE_BLOCKED");
    }

    @Test
    void blocksSensitiveFilesIncludingSubmoduleGitFile(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve(".git"));
        Files.writeString(root.resolve(".git/config"), "[core]");
        Files.createDirectories(root.resolve("libs/sub"));
        Files.writeString(root.resolve("libs/sub/.git"), "gitdir: ../../.git/modules/libs/sub");
        Files.writeString(root.resolve(".env"), "DB_PASS=123");
        Files.writeString(root.resolve(".env.production"), "API_KEY=secret");
        Files.writeString(root.resolve("server.pem"), "-----BEGIN CERTIFICATE-----");
        Files.writeString(root.resolve("private.key"), "secret");
        Files.writeString(root.resolve("id_rsa"), "ssh-rsa");
        Files.writeString(root.resolve("id_ed25519.pub"), "ssh-ed25519");

        for (String blocked : new String[]{
                ".git",
                ".git/config",
                "libs/sub/.git",
                ".env",
                ".env.production",
                "server.pem",
                "private.key",
                "id_rsa",
                "id_ed25519.pub"
        }) {
            assertThatThrownBy(() -> sandbox.resolveFileOrDir(root, blocked))
                    .as("Expected sensitive path %s to be blocked", blocked)
                    .isInstanceOf(AppException.class)
                    .extracting("code")
                    .isEqualTo("SENSITIVE_PATH_BLOCKED");
        }
    }

    @Test
    void validatesHostSubdirectoryWithinMountRoot(@TempDir Path temp) throws Exception {
        Path mountRoot = Files.createDirectories(temp.resolve("mnt"));
        Path validSub = Files.createDirectories(mountRoot.resolve("team/demo"));
        Path outsideDir = Files.createDirectories(temp.resolve("outside"));
        Files.createSymbolicLink(mountRoot.resolve("evil-link"), outsideDir);

        assertThat(sandbox.resolveHostSubDirectory(mountRoot, "team/demo")).isEqualTo(validSub.toRealPath());
        assertThatThrownBy(() -> sandbox.resolveHostSubDirectory(mountRoot, "../outside"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> sandbox.resolveHostSubDirectory(mountRoot, "evil-link"))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("SYMLINK_ESCAPE_BLOCKED");
        assertThatThrownBy(() -> sandbox.resolveHostSubDirectory(mountRoot, "missing-dir"))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("DIRECTORY_NOT_FOUND");
    }
}
