package com.consultai.consult;

import com.consultai.project.GitSubmoduleInitializer;
import com.consultai.project.ProjectEntity;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.errors.LargeObjectException;
import org.eclipse.jgit.lib.BlobBasedConfig;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.submodule.SubmoduleWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.TreeMap;

final class SourceRevision {
    private SourceRevision() {}

    static String finish(ProjectEntity project, String initial) {
        if (initial == null || !initial.startsWith("Git · ")) return initial;
        String latest = capture(project);
        if (initial.equals(latest)) return initial;
        return initial + "（分析期间版本发生变化，结束时：" + (latest == null ? "无法读取" : latest) + "）";
    }

    static String capture(ProjectEntity project) {
        String location = project.rootPath();
        if (location == null) return null;
        Path root = Path.of(location);
        if ("ZIP".equals(project.sourceType())) {
            // Uploads have separate immutable version directories. Never expose their parent paths.
            Path version = root.getFileName();
            return version != null && version.toString().matches("v[0-9]+--?[0-9]+")
                    ? "ZIP · " + version : null;
        }
        if ("DIR".equals(project.sourceType()) && !Files.exists(root.resolve(".git"))) {
            return "本地目录 · 无版本标识";
        }
        if (!"GIT".equals(project.sourceType()) && !"DIR".equals(project.sourceType())) return null;
        try (Git git = Git.open(root.toFile())) {
            Repository repo = git.getRepository();
            var head = repo.resolve(Constants.HEAD);
            if (head == null) return null;
            String ref = repo.getFullBranch();
            String branch = ref != null && ref.startsWith(Constants.R_HEADS)
                    ? Repository.shortenRefName(ref) : "detached HEAD";
            return "Git · " + branch + " @ " + head.name() + submoduleRevision(repo, head);
        } catch (IOException e) {
            return null;
        }
    }

    private static String submoduleRevision(Repository repo, ObjectId head) {
        if (repo.isBare()) return "";
        var revisions = new SubmoduleRevisions();
        try {
            revisions.collect(repo, head, repo.getWorkTree().toPath().toRealPath(), "", 1);
        } catch (IOException | ConfigInvalidException | LargeObjectException | IllegalArgumentException e) {
            revisions.incomplete = true;
        }
        String status = revisions.incomplete ? "（子模块版本未完全核实）" : "";
        if (revisions.changed.isEmpty()) return status;
        var digest = Constants.newMessageDigest();
        revisions.changed.forEach((path, commit) -> {
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(Constants.encodeASCII(commit.name()));
        });
        String fingerprint = HexFormat.of().formatHex(digest.digest(), 0, 10);
        String commits = revisions.changed.size() == 1
                ? "子模块实际提交 " + revisions.changed.firstEntry().getValue().name()
                : revisions.changed.size() + " 个子模块偏离锁定提交";
        return " · " + commits + "（组合标识 " + fingerprint + "）" + status;
    }

    private static final class SubmoduleRevisions {
        private final TreeMap<String, ObjectId> changed = new TreeMap<>();
        private int visited;
        private boolean incomplete;

        void collect(Repository repo, ObjectId head, Path workTree, String prefix, int depth)
                throws IOException, ConfigInvalidException {
            try (var walk = new RevWalk(repo)) {
                var tree = walk.parseCommit(head).getTree();
                try (var modules = TreeWalk.forPath(repo, ".gitmodules", tree)) {
                    if (modules == null || modules.getFileMode(0).getObjectType() != Constants.OBJ_BLOB
                            || FileMode.SYMLINK.equals(modules.getFileMode(0))) return;
                    var config = new BlobBasedConfig(null, repo.open(modules.getObjectId(0)).getBytes(1024 * 1024));
                    for (String name : config.getSubsections("submodule")) {
                        if (++visited > GitSubmoduleInitializer.MAX_TOTAL_SUBMODULES || depth > GitSubmoduleInitializer.MAX_DEPTH) {
                            throw new IOException("Submodule traversal limit reached");
                        }
                        collectChild(repo, tree, config.getString("submodule", name, "path"), workTree, prefix, depth);
                    }
                }
            }
        }

        private void collectChild(Repository repo, RevTree tree, String path, Path workTree, String prefix, int depth)
                throws IOException, ConfigInvalidException {
            if (path == null || path.isBlank()) return;
            try (var link = TreeWalk.forPath(repo, path, tree)) {
                if (link == null || !FileMode.GITLINK.equals(link.getFileMode(0))) return;
                Path childDir = workTree.resolve(path).normalize();
                if (!childDir.startsWith(workTree) || !Files.exists(childDir.resolve(".git"))
                        || !childDir.equals(childDir.toRealPath())) {
                    incomplete = true;
                    return;
                }
                try (var child = SubmoduleWalk.getSubmoduleRepository(repo, path)) {
                    if (child == null) {
                        incomplete = true;
                        return;
                    }
                    Path gitDir = child.getDirectory().toPath().toRealPath();
                    // A normal submodule stores Git data in its own tree or the parent's Git directory.
                    if (!gitDir.startsWith(childDir) && !gitDir.startsWith(repo.getDirectory().toPath().toRealPath())) {
                        incomplete = true;
                        return;
                    }
                    ObjectId actual = child.resolve(Constants.HEAD);
                    if (actual == null) {
                        incomplete = true;
                        return;
                    }
                    String relative = prefix + path;
                    if (!actual.equals(link.getObjectId(0))) changed.put(relative, actual);
                    collect(child, actual, childDir, relative + "/", depth + 1);
                }
            }
        }
    }
}
