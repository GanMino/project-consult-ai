package com.consultai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Externalized application configuration bound from environment variables.
 */
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String secretKey;
    private String jwtSecret;
    private Duration jwtTtl = Duration.ofHours(24);
    private String hostProjectsRoot;
    private String hostProjectsMountDir;
    private String managedDataDir = "/data/projects";
    private int agentMaxIterations = 25;
    private long zipMaxUncompressedBytes = 1073741824L;
    private int zipMaxEntries = 50000;
    private String adminUsername = "admin";
    private String adminPassword;

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public Duration getJwtTtl() {
        return jwtTtl;
    }

    public void setJwtTtl(Duration jwtTtl) {
        this.jwtTtl = jwtTtl;
    }

    public String getHostProjectsRoot() {
        return hostProjectsRoot;
    }

    public void setHostProjectsRoot(String hostProjectsRoot) {
        this.hostProjectsRoot = hostProjectsRoot;
    }

    public String getHostProjectsMountDir() {
        return hostProjectsMountDir;
    }

    public void setHostProjectsMountDir(String hostProjectsMountDir) {
        this.hostProjectsMountDir = hostProjectsMountDir;
    }

    public String getManagedDataDir() {
        return managedDataDir;
    }

    public void setManagedDataDir(String managedDataDir) {
        this.managedDataDir = managedDataDir;
    }

    public int getAgentMaxIterations() {
        return agentMaxIterations;
    }

    public void setAgentMaxIterations(int agentMaxIterations) {
        this.agentMaxIterations = agentMaxIterations;
    }

    public long getZipMaxUncompressedBytes() {
        return zipMaxUncompressedBytes;
    }

    public void setZipMaxUncompressedBytes(long zipMaxUncompressedBytes) {
        this.zipMaxUncompressedBytes = zipMaxUncompressedBytes;
    }

    public int getZipMaxEntries() {
        return zipMaxEntries;
    }

    public void setZipMaxEntries(int zipMaxEntries) {
        this.zipMaxEntries = zipMaxEntries;
    }

    public String getAdminUsername() {
        return adminUsername;
    }

    public void setAdminUsername(String adminUsername) {
        this.adminUsername = adminUsername;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public void setAdminPassword(String adminPassword) {
        this.adminPassword = adminPassword;
    }
}
