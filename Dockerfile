# syntax=docker/dockerfile:1

# ---- Stage 1: Build Spring Boot executable JAR ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace

# Cache Maven dependencies before copying sources
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B clean package -DskipTests

# ---- Stage 2: Minimal Linux JRE 17 runtime for Render ----
FROM eclipse-temurin:17-jre
WORKDIR /app

# Create non-root user for container security
RUN groupadd --system app && useradd --system --gid app app

COPY --from=build --chown=app:app /workspace/target/cinematic-bgm-generator-1.0.0.jar /app/app.jar

USER app:app

# Default fallback port; Render injects PORT which Spring Boot binds via server.port=${PORT:${SERVER_PORT:8080}}
EXPOSE 8080

# Container-aware JVM defaults (can be overridden cleanly via Render JAVA_TOOL_OPTIONS env var)
ENV JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=70.0 -XX:InitialRAMPercentage=35.0 -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
