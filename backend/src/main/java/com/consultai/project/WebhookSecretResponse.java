package com.consultai.project;

import java.util.UUID;

/**
 * Response returned when rotating or clearing a Git project's webhook secret.
 */
public record WebhookSecretResponse(
        UUID projectId,
        boolean hasWebhookSecret,
        String secret,
        String webhookPath
) {
}
