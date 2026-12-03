package com.consultai.project;

import org.eclipse.jgit.errors.TransportException;
import org.eclipse.jgit.transport.CredentialItem;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.URIish;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GitCredentialAuthTest {

    @Test
    void buildsGogsPatCandidateFirstWhenOnlyTokenProvided() throws Exception {
        GitCredential tokenOnly = new GitCredential("", "gogs-pat-123456");
        List<CredentialsProvider> providers = tokenOnly.toCandidateProviders();

        assertThat(providers).hasSize(3);
        assertCred(providers.get(0), "gogs-pat-123456", "");
        assertCred(providers.get(1), "oauth2", "gogs-pat-123456");
        assertCred(providers.get(2), "git", "gogs-pat-123456");
    }

    @Test
    void includesPatFallbackWhenBothUsernameAndTokenProvided() throws Exception {
        GitCredential userAndToken = new GitCredential("alice", "gogs-pat-123456");
        List<CredentialsProvider> providers = userAndToken.toCandidateProviders();

        assertThat(providers).hasSize(2);
        assertCred(providers.get(0), "alice", "gogs-pat-123456");
        assertCred(providers.get(1), "gogs-pat-123456", "");
    }

    @Test
    void detectsJGitNotAuthorizedAcrossCauseChain() {
        TransportException authEx = new TransportException(
                "http://git.example.com:3000/org/repo.git: not authorized"
        );
        RuntimeException wrapped = new RuntimeException("clone failed", authEx);
        TransportException networkEx = new TransportException("Connection refused");

        assertThat(GitRepositoryService.isAuthFailure(wrapped)).isTrue();
        assertThat(GitRepositoryService.isAuthFailure(networkEx)).isFalse();
        assertThat(new GitCredential(" ", " ").toCandidateProviders()).isEmpty();
    }

    private void assertCred(CredentialsProvider provider, String expectedUser, String expectedPass) throws Exception {
        URIish dummyUri = new URIish("http://git.example.com:3000/org/repo.git");
        CredentialItem.Username userItem = new CredentialItem.Username();
        CredentialItem.Password passItem = new CredentialItem.Password();
        assertThat(provider.get(dummyUri, userItem, passItem)).isTrue();
        assertThat(userItem.getValue()).isEqualTo(expectedUser);
        assertThat(new String(passItem.getValue())).isEqualTo(expectedPass);
    }
}
