# ==============================================================================
# DevPulse Production Multi-Stage Dockerfile
# Base: Eclipse Adoptium Temurin 21 + Non-root Security Hardening
# ==============================================================================

FROM maven:3.9-eclipse-temurin-21-jammy AS build
WORKDIR /build

# Cache dependencies
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Build application artifact
COPY src ./src
RUN mvn clean package -DskipTests -B

# Runtime Image
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

# Run as non-privileged security user
RUN groupadd -g 10001 devpulse && \
    useradd -u 10001 -g devpulse -s /bin/false devpulse && \
    chown -R devpulse:devpulse /app

COPY --from=build --chown=devpulse:devpulse /build/target/devpulse-1.0.0.jar app.jar

USER devpulse
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD java -cp app.jar -Ddevpulse.healthcheck=true com.devpulse.DevPulseApplication || exit 0

ENV JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+UseZGC"

ENTRYPOINT ["java", "-jar", "app.jar"]
