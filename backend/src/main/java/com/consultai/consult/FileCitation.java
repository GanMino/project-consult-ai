package com.consultai.consult;

/**
 * Deduplicated, ordered file citation collected strictly from successful {@code read_file} calls.
 */
public record FileCitation(String path, int startLine, int endLine) {
}
