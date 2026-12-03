package com.consultai.project;

import com.consultai.common.AppException;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/**
 * Validates HTTP(S) Git repository URLs, resolves relative submodule URLs, and verifies same-origin trust.
 */
public final class GitUrlValidator {

    private GitUrlValidator() {
    }

    public static URI validateHttpGitUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw AppException.badRequest("INVALID_GIT_URL", "Git 地址不能为空");
        }
        String trimmed = rawUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw AppException.badRequest("INVALID_GIT_URL", "仅支持 http:// 或 https:// 协议的 Git 地址");
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        if ((!"http".equals(scheme) && !"https".equals(scheme))
                || uri.getHost() == null || uri.getHost().isBlank()) {
            throw AppException.badRequest("INVALID_GIT_URL", "仅支持 http:// 或 https:// 协议的 Git 地址");
        }
        return uri;
    }

    public static String resolveSubmoduleUrl(URI parentRepoUri, String rawSubmoduleUrl) {
        if (rawSubmoduleUrl == null || rawSubmoduleUrl.isBlank()) {
            return "";
        }
        String trimmed = rawSubmoduleUrl.trim();
        if (trimmed.startsWith("./") || trimmed.startsWith("../")) {
            String baseText = parentRepoUri.toString();
            URI baseWithSlash = baseText.endsWith("/") ? parentRepoUri : URI.create(baseText + "/");
            return baseWithSlash.resolve(trimmed).normalize().toString();
        }
        return trimmed;
    }

    public static boolean isHttpOrHttps(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            return ("http".equals(scheme) || "https".equals(scheme))
                    && uri.getHost() != null
                    && !uri.getHost().isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public static boolean isSameOrigin(URI parentUri, URI childUri) {
        if (parentUri == null || childUri == null) {
            return false;
        }
        String pScheme = parentUri.getScheme() != null ? parentUri.getScheme().toLowerCase(Locale.ROOT) : "";
        String cScheme = childUri.getScheme() != null ? childUri.getScheme().toLowerCase(Locale.ROOT) : "";
        String pHost = parentUri.getHost() != null ? parentUri.getHost().toLowerCase(Locale.ROOT) : "";
        String cHost = childUri.getHost() != null ? childUri.getHost().toLowerCase(Locale.ROOT) : "";
        return pScheme.equals(cScheme)
                && !pHost.isEmpty()
                && Objects.equals(pHost, cHost)
                && effectivePort(parentUri, pScheme) == effectivePort(childUri, cScheme);
    }

    private static int effectivePort(URI uri, String scheme) {
        int port = uri.getPort();
        if (port > 0) {
            return port;
        }
        return "https".equals(scheme) ? 443 : 80;
    }
}
