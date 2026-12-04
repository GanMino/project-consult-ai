package com.consultai.consult;

/**
 * Deduplicated, ordered file citation collected strictly from successful {@code read_file} calls.
 */
public record FileCitation(String path, int startLine, int endLine, java.util.UUID projectId, String projectName) {
    public FileCitation(String path, int startLine, int endLine) {
        this(path, startLine, endLine, null, null);
    }
}
