package com.putl.agentservice.runtime.resource;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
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
        return new Snapshot(projectId, Map.copyOf(index(files)));
    }

    static final class Snapshot {

        private final String projectId;
        private final Map<String, String> files;

        private Snapshot(String projectId, Map<String, String> files) {
            this.projectId = projectId;
            this.files = files;
        }

        List<String> paths() {
            return files.keySet().stream().sorted().toList();
        }

        ReadResult read(String requestedPath, String expectedVersion, Integer startOffset, Integer endOffset,
                        int maxLength) {
            String path = relativePath(requestedPath);
            String content = files.get(path);
            ResourceType type = resourceType(path);
            if (content == null) {
                return new ReadResult(Status.MISSING, projectId, path, type, null, null, List.of());
            }
            String version = version(content);
            if (expectedVersion != null && !version.equals(expectedVersion)) {
                return new ReadResult(Status.CHANGED, projectId, path, type, version, null, List.of());
            }

            int start = startOffset == null ? 0 : startOffset;
            int requestedEnd = endOffset == null ? content.length() : endOffset;
            if (start < 0 || requestedEnd < start || requestedEnd > content.length()
                    || splitsSurrogatePair(content, start) || splitsSurrogatePair(content, requestedEnd)) {
                throw new IllegalArgumentException("资料摘录范围无效，请使用原文的 UTF-16 边界");
            }
            int end = start + Math.min(requestedEnd - start, maxLength);
            if (splitsSurrogatePair(content, end)) {
                end--;
            }
            Status status = start == 0 && end == content.length() ? Status.FOUND : Status.PARTIAL;
            return new ReadResult(status, projectId, path, type, version,
                    new Excerpt(start, end, content.substring(start, end)), scopedRules(path, files));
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
        if (path == null || path.isBlank() || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0
                || path.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("资料须使用项目相对路径");
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isBlank() || ".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("资料须使用项目相对路径");
            }
        }
        return path;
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

    private static List<RuleReference> scopedRules(String path, Map<String, String> files) {
        List<RuleReference> rules = new ArrayList<>();
        int boundary = path.lastIndexOf('/');
        while (true) {
            String prefix = path.substring(0, boundary + 1);
            for (String ruleName : RULE_NAMES) {
                String rulePath = prefix + ruleName;
                String text = files.get(rulePath);
                // 约定按最近目录优先。读取约定本身时，避免返回指向自己的依赖。
                if (text != null && !rulePath.equals(path)) {
                    rules.add(new RuleReference(rulePath, prefix, version(text)));
                }
            }
            if (boundary < 0) {
                return List.copyOf(rules);
            }
            boundary = path.lastIndexOf('/', boundary - 1);
        }
    }

    private static boolean splitsSurrogatePair(String content, int offset) {
        return offset > 0 && offset < content.length()
                && Character.isSurrogatePair(content.charAt(offset - 1), content.charAt(offset));
    }

    private static String version(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("无法计算资料指纹", ex);
        }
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
