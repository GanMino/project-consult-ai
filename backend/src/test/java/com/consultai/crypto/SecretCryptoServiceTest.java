package com.consultai.crypto;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretCryptoServiceTest {

    private static final String VALID_BASE64_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Test
    void encryptDecryptRoundTripUsesRandomIv() {
        SecretCryptoService service = new SecretCryptoService(VALID_BASE64_KEY);
        String plaintext = "sk-live-super-secret-token-1234";

        byte[] cipher1 = service.encrypt(plaintext);
        byte[] cipher2 = service.encrypt(plaintext);

        assertThat(cipher1).isNotEqualTo(cipher2);
        assertThat(service.decrypt(cipher1)).isEqualTo(plaintext);
        assertThat(service.decrypt(cipher2)).isEqualTo(plaintext);
    }

    @Test
    void rejectsInvalidKeyLengthsAndBlankKeys() {
        String shortKey = Base64.getEncoder().encodeToString("too-short".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> new SecretCryptoService(shortKey))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretCryptoService("   "))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretCryptoService("!!!not-base64!!!"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void masksKeysSafely() {
        SecretCryptoService service = new SecretCryptoService(VALID_BASE64_KEY);

        assertThat(service.mask("sk-1234567890abcd")).isEqualTo("sk-****abcd");
        assertThat(service.mask("short")).isEqualTo("****");
        assertThat(service.mask("1234567")).isEqualTo("****");
        assertThat(service.mask("   ")).isEmpty();
        assertThat(service.mask(null)).isEmpty();
    }

    @Test
    void sanitizerRedactsExplicitSecretsBearerAndQueryKeys() {
        String raw = "Failed calling https://api.example.com/v1?key=abc123&api_key=xyz999 "
                + "with header Bearer eyJhbGciOiJIUzI1NiJ9.foo.bar and key sk-mysecret";

        String sanitized = SecretSanitizer.sanitize(raw, "sk-mysecret");

        assertThat(sanitized)
                .doesNotContain("sk-mysecret")
                .doesNotContain("abc123")
                .doesNotContain("xyz999")
                .doesNotContain("eyJhbGciOiJIUzI1NiJ9.foo.bar")
                .contains("?key=[REDACTED]")
                .contains("&api_key=[REDACTED]")
                .contains("Bearer [REDACTED]")
                .contains("[REDACTED]");
    }
}
