package com.consultai.consult;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tracks files actually read via {@code read_file} during a single question turn,
 * merging line ranges, counting reads, and returning up to 20 ordered citations.
 */
public class CitationCollector {

    public static final int MAX_CITATIONS = 20;

    private static final class Entry {
        final String path;
        final java.util.UUID projectId;
        final String projectName;
        int startLine;
        int endLine;
        int readCount;
        final int order;

        Entry(String path, int startLine, int endLine, int order, java.util.UUID projectId, String projectName) {
            this.projectId = projectId;
            this.projectName = projectName;
            this.path = path;
            this.startLine = startLine;
            this.endLine = endLine;
            this.readCount = 1;
            this.order = order;
        }
    }

    private final Map<String, Entry> byPath = new LinkedHashMap<>();
    private int sequence = 0;

    public void recordRead(String path, int startLine, int endLine) {
        recordRead(path, startLine, endLine, null, null);
    }

    public void recordRead(String path, int startLine, int endLine, java.util.UUID projectId, String projectName) {
        if (path == null || path.isBlank()) {
            return;
        }
        int safeStart = Math.max(1, startLine);
        int safeEnd = Math.max(safeStart, endLine);
        String key = projectId + ":" + path;
        Entry existing = byPath.get(key);
        if (existing == null) {
            byPath.put(key, new Entry(path, safeStart, safeEnd, sequence++, projectId, projectName));
        } else {
            existing.startLine = Math.min(existing.startLine, safeStart);
            existing.endLine = Math.max(existing.endLine, safeEnd);
            existing.readCount++;
        }
    }

    public List<FileCitation> toCitations() {
        return byPath.values().stream()
                .sorted(Comparator.<Entry>comparingInt(e -> e.readCount).reversed()
                        .thenComparingInt(e -> e.order))
                .limit(MAX_CITATIONS)
                .map(e -> new FileCitation(e.path, e.startLine, e.endLine, e.projectId, e.projectName))
                .toList();
    }
}
