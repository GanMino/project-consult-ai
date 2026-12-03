package com.consultai.project;

import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * Encrypted at rest inside {@code project.git_credential_enc}; never returned in API responses.
 */
public record GitCredential(String username, String token) {

    public boolean hasCredentials() {
        return (username != null && !username.isBlank()) || (token != null && !token.isBlank());
    }

    /**
     * Builds ordered Basic Auth candidate providers covering standard {@code username:token},
     * Gogs/Gitea/GitHub PAT-as-username ({@code <token>:""}), GitLab ({@code oauth2:<token>}),
     * and generic ({@code git:<token>}) conventions.
     */
    public List<CredentialsProvider> toCandidateProviders() {
        if (!hasCredentials()) {
            return List.of();
        }
        String cleanUser = username != null ? username.trim() : "";
        String cleanToken = token != null ? token.trim() : "";
        List<CredentialsProvider> candidates = new ArrayList<>();

        if (cleanUser.isEmpty()) {
            candidates.add(new UsernamePasswordCredentialsProvider(cleanToken, ""));
            candidates.add(new UsernamePasswordCredentialsProvider("oauth2", cleanToken));
            candidates.add(new UsernamePasswordCredentialsProvider("git", cleanToken));
        } else if (!cleanToken.isEmpty()) {
            candidates.add(new UsernamePasswordCredentialsProvider(cleanUser, cleanToken));
            candidates.add(new UsernamePasswordCredentialsProvider(cleanToken, ""));
        } else {
            candidates.add(new UsernamePasswordCredentialsProvider(cleanUser, ""));
        }
        return List.copyOf(candidates);
    }

    public CredentialsProvider toCredentialsProvider() {
        List<CredentialsProvider> candidates = toCandidateProviders();
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    public String[] secrets() {
        return new String[]{token, username};
    }
}
