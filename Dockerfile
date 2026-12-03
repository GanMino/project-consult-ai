ARG BASE_IMAGE_PREFIX=""

# -------- Stage 1: Build Frontend --------
FROM ${BASE_IMAGE_PREFIX}node:22-slim AS frontend-builder
WORKDIR /build/frontend
COPY frontend/package.json ./
RUN npm install --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

# -------- Stage 2: Build Backend (with static frontend) --------
FROM ${BASE_IMAGE_PREFIX}maven:3.9.11-eclipse-temurin-21 AS backend-builder
ARG MAVEN_MIRROR_URL=""
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/src ./src
COPY --from=frontend-builder /build/frontend/dist ./src/main/resources/static
RUN --mount=type=cache,target=/root/.m2/repository \
    if [ -n "$MAVEN_MIRROR_URL" ]; then \
      mkdir -p /root/.m2 && \
      printf '<settings><mirrors><mirror><id>custom</id><mirrorOf>*</mirrorOf><url>%s</url><blocked>false</blocked></mirror></mirrors></settings>\n' "$MAVEN_MIRROR_URL" > /root/.m2/settings.xml; \
    fi \
    && mvn -B --no-transfer-progress -DskipTests package

# -------- Stage 3: Runtime (multi-arch amd64/arm64 + ripgrep) --------
FROM ${BASE_IMAGE_PREFIX}eclipse-temurin:21-jre-noble AS runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends ripgrep curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system app \
    && useradd --system --gid app --home /app app \
    && mkdir -p /app /data/projects /mnt/projects \
    && chown -R app:app /app /data/projects

WORKDIR /app
COPY --from=backend-builder /build/backend/target/project-consult-ai-*.jar /app/app.jar
USER app
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD curl -fsS http://127.0.0.1:8080/api/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
