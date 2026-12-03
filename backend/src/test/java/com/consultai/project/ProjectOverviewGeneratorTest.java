package com.consultai.project;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProjectOverviewGeneratorTest {

    @Test
    void detectsTopAndSubmoduleTechStacksAndExcludesSensitiveEntries(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project></project>");
        Files.writeString(root.resolve("README.md"), "# Consult Platform\nReads code safely.");
        Files.writeString(root.resolve(".env"), "SECRET=abc");
        Files.createDirectories(root.resolve(".git"));
        Files.writeString(root.resolve(".git/HEAD"), "ref: refs/heads/main");
        Files.createDirectories(root.resolve("node_modules/pkg"));
        Files.createDirectories(root.resolve("frontend"));
        Files.writeString(root.resolve("frontend/package.json"), """
                {"dependencies":{"vue":"^3.5.0","typescript":"^5.7.0"}}
                """);
        Files.createDirectories(root.resolve("libs/core-go"));
        Files.writeString(root.resolve("libs/core-go/go.mod"), "module example.com/core");
        Files.writeString(root.resolve(".gitmodules"), """
                [submodule "frontend"]
                    path = frontend
                    url = https://git.example.com/org/frontend.git
                [submodule "libs/core-go"]
                    path = libs/core-go
                    url = ../core-go.git
                """);

        ProjectOverviewGenerator generator = new ProjectOverviewGenerator(
                new ProjectPathSandbox(),
                new GitSubmoduleInitializer(),
                new ObjectMapper()
        );
        SubmoduleSyncReport report = new SubmoduleSyncReport(
                List.of(
                        new SubmoduleStatusItem("frontend", "../frontend.git", "https://git.example.com/org/frontend.git", "OK", "已同步"),
                        new SubmoduleStatusItem("libs/core-go", "../core-go.git", "https://git.example.com/org/core-go.git", "OK", "已同步")
                ),
                List.of()
        );

        String overview = generator.generate(root, report);

        assertThat(overview)
                .contains("Java / Maven")
                .contains("[frontend] Node.js / TypeScript / Vue")
                .contains("[libs/core-go] Go")
                .contains("Git 子模块清单")
                .contains("`frontend` [OK]")
                .contains("`libs/core-go` [OK]")
                .contains("README 摘要")
                .contains("Consult Platform")
                .doesNotContain(".env")
                .doesNotContain(".git/")
                .doesNotContain("node_modules");
    }
}
