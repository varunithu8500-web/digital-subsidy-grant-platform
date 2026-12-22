# syntax=docker/dockerfile:1

# ── Stage 1: Build JAR with Maven & Java 21 ──────────────────
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# Cache dependencies first
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Copy source and package application
COPY src ./src
RUN mvn package -DskipTests -B

# ── Stage 2: Minimal non-root Java 21 JRE runtime ────────────
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Create dedicated non-root user and upload directory, and install su-exec for safe privilege drop
RUN apk add --no-cache su-exec \
    && addgroup -S dsgp && adduser -S dsgp -G dsgp \
    && mkdir -p /app/uploads \
    && chown -R dsgp:dsgp /app

COPY docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
RUN sed -i 's/\r$//' /usr/local/bin/docker-entrypoint.sh \
    && chmod 755 /usr/local/bin/docker-entrypoint.sh

COPY --from=build --chown=dsgp:dsgp /build/target/digital-subsidy-grant-platform-0.0.1-SNAPSHOT.jar /app/app.jar

EXPOSE 8080

ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
CMD ["java", "-jar", "/app/app.jar"]
