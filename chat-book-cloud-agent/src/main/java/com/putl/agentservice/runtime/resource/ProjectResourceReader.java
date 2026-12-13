package com.putl.agentservice.runtime.resource;

import online.putl.harness.runtime.workspace.TextSnapshot;
import org.springframework.stereotype.Component;

import java.nio.charset.CharacterCodingException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class ProjectResourceReader {

    private static final List<String> RULE_NAMES = List.of("AGENTS.md", "CLAUDE.md");

    /** 只读取本轮快照。项目路径是来源标识，不能访问宿主机文件系统。 */
    public ReadResult read(ReadRequest request) {
        return open(request.projectId(), request.files())
                .read(request.path(), request.expectedVersion(), request.startOffset(), request.endOffset(), Integer.MAX_VALUE);
    }

    Snapshot open(String projectId, List<ProjectFile> files) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("请提供资料所属项目");
        }
        return new Snapshot(projectId, new TextSnapshot(index(files), RULE_NAMES));
    }

    static final class Snapshot {

        private final String projectId;
        private final TextSnapshot files;

        private Snapshot(String projectId, TextSnapshot files) {
            this.projectId = projectId;
            this.files = files;
        }

        List<String> paths() {
            return files.paths();
        }

        ReadResult read(String requestedPath, String expectedVersion, Integer startOffset, Integer endOffset,
                        int maxLength) {
            String path = relativePath(requestedPath);
            TextSnapshot.Read read;
            try {
                read = files.read(path, expectedVersion, startOffset, endOffset, maxLength);
            } catch (IllegalArgumentException invalid) {
                if (invalid.getCause() instanceof CharacterCodingException) {
                    throw new IllegalArgumentException("资料或适用的约定文件包含无效的 Unicode 字符", invalid);
                }
                throw new IllegalArgumentException("资料摘录范围无效，请使用原文的 UTF-16 边界", invalid);
            }
            var part = read.excerpt();
            var excerpt = part == null ? null : new Excerpt(part.start(), part.end(), part.text());
            var rules = read.rules().stream()
                    .map(rule -> new RuleReference(rule.path(), rule.scope(), rule.version())).toList();
            return new ReadResult(Status.valueOf(read.status().name()), projectId, path,
                    resourceType(path), read.version(), excerpt, rules);
        }
    }

    private static Map<String, String> index(List<ProjectFile> entries) {
        Map<String, String> files = new HashMap<>();
        if (entries == null) {
            return files;
        }
        for (ProjectFile file : entries) {
            if (file == null || file.text() == null) {
                throw new IllegalArgumentException("项目快照中的资料须提供文本");
            }
            String path = relativePath(file.path());
            if (files.putIfAbsent(path, file.text()) != null) {
                throw new IllegalArgumentException("项目快照包含重复路径：" + path);
            }
        }
        return files;
    }

    private static String relativePath(String path) {
        try {
            return TextSnapshot.requirePath(path);
        } catch (IllegalArgumentException invalidPath) {
            throw new IllegalArgumentException("资料须使用项目相对路径", invalidPath);
        }
    }

    private static ResourceType resourceType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".vue")) {
            return ResourceType.VUE;
        }
        if (lower.endsWith(".md")) {
            return ResourceType.MARKDOWN;
        }
        return ResourceType.TEXT;
    }

    public record ReadRequest(String projectId, List<ProjectFile> files, String path, String expectedVersion,
                              Integer startOffset, Integer endOffset) {
    }

    public record ProjectFile(String path, String text) {
    }

    public record ReadResult(Status status, String projectId, String path, ResourceType type, String version,
                             Excerpt excerpt, List<RuleReference> rules) {
    }

    public record Excerpt(int startOffset, int endOffset, String text) {
    }

    /** scope 是包含约定的目录前缀，空串表示项目根。 */
    public record RuleReference(String path, String scope, String version) {
    }

    public enum Status {
        FOUND, PARTIAL, MISSING, CHANGED
    }

    public enum ResourceType {
        VUE, MARKDOWN, TEXT
    }
}
