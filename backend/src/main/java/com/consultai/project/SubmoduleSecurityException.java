package com.consultai.project;

/**
 * Fatal security violation detected inside {@code .gitmodules} (e.g., {@code file://} or path traversal).
 */
public class SubmoduleSecurityException extends RuntimeException {

    public SubmoduleSecurityException(String message) {
        super(message);
    }
}
