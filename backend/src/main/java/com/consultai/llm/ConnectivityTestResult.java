package com.consultai.llm;

public record ConnectivityTestResult(boolean success, long latencyMs, String message) {
}
