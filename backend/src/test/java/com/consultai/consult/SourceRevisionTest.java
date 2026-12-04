package com.consultai.consult;

import com.consultai.project.ProjectEntity;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SourceRevisionTest {
    @TempDir Path temp;

    @Test void readsActualCommitAndBranchAtCaptureTime() throws Exception {
        var project = mock(ProjectEntity.class);
        when(project.sourceType()).thenReturn("GIT");
        when(project.rootPath()).thenReturn(temp.toString());
        try (Git git = Git.init().setDirectory(temp.toFile()).setInitialBranch("feature").call()) {
            var first = git.commit().setMessage("first").setAuthor("test", "test@example.org").call();
            String stored = SourceRevision.capture(project);
            assertThat(stored).isEqualTo("Git · feature @ " + first.name());
            git.commit().setMessage("second").setAuthor("test", "test@example.org").call();
            assertThat(SourceRevision.finish(project, stored)).startsWith(stored).contains("分析期间版本发生变化");
        }
    }

    @Test void recordsOnlyZipVersionAndLeavesMissingMetadataUnknown() {
        var project = mock(ProjectEntity.class);
        when(project.sourceType()).thenReturn("ZIP");
        when(project.rootPath()).thenReturn("/internal/project/v123-456", "/unknown");
        assertThat(SourceRevision.capture(project)).isEqualTo("ZIP · v123-456");
        assertThat(SourceRevision.capture(project)).isNull();
    }

    @Test void identifiesActualNestedCommitsWithoutExposingPaths() throws Exception {
        var project = mock(ProjectEntity.class);
        when(project.sourceType()).thenReturn("GIT");
        when(project.rootPath()).thenReturn(temp.toString());
        Path childDir = temp.resolve("internal-child");
        Path nestedDir = childDir.resolve("private-addon");
        try (var root = Git.init().setDirectory(temp.toFile()).setInitialBranch("master").call();
             var child = Git.init().setDirectory(childDir.toFile()).setInitialBranch("release").call();
             var nested = Git.init().setDirectory(nestedDir.toFile()).setInitialBranch("topic").call()) {
            var lockedNested = nested.commit().setMessage("initial").setAuthor("test", "test@example.org").call();
            stageSubmodule(child, nestedDir);
            child.commit().setMessage("lock addon").setAuthor("test", "test@example.org").call();
            stageSubmodule(root, childDir);
            var rootCommit = root.commit().setMessage("lock child").setAuthor("test", "test@example.org").call();
            String locked = "Git · master @ " + rootCommit.name();
            Files.writeString(temp.resolve(".gitmodules"), "    branch = future-branch\n", StandardOpenOption.APPEND);
            assertThat(SourceRevision.capture(project)).isEqualTo(locked);

            var newNested = nested.commit().setMessage("new addon").setAuthor("test", "test@example.org").call();
            String oneChange = SourceRevision.capture(project);
            assertThat(oneChange).startsWith(locked).contains(newNested.name()).doesNotContain("internal-child", "private-addon");
            assertThat(SourceRevision.finish(project, locked)).contains("分析期间版本发生变化", oneChange);
            assertThat(SourceRevision.finish(project, oneChange)).isEqualTo(oneChange);

            child.commit().setMessage("new child").setAuthor("test", "test@example.org").call();
            String twoChanges = SourceRevision.capture(project);
            assertThat(twoChanges).startsWith(locked).contains("2 个子模块").doesNotContain("internal-child", "private-addon");
            nested.commit().setMessage("advance again").setAuthor("test", "test@example.org").call();
            assertThat(SourceRevision.capture(project)).isNotEqualTo(twoChanges);

            nested.checkout().setName(lockedNested.name()).call();
            assertThat(SourceRevision.capture(project)).contains("子模块实际提交", child.getRepository().resolve("HEAD").name());
        }
        Files.move(childDir, temp.resolve("uninitialized-child"));
        assertThat(SourceRevision.capture(project)).contains("子模块版本未完全核实").doesNotContain("internal-child");
    }

    private void stageSubmodule(Git parent, Path childDir) throws Exception {
        String path = childDir.getFileName().toString();
        Path workTree = parent.getRepository().getWorkTree().toPath();
        Files.writeString(workTree.resolve(".gitmodules"), "[submodule \"" + path + "\"]\n"
                + "    path = " + path + "\n    url = https://example.org/repo.git\n");
        parent.add().addFilepattern(".gitmodules").addFilepattern(path).call();
    }
}
