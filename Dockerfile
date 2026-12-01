# syntax=docker/dockerfile:1

# ---- Build stage: compile and package with the Maven wrapper (tests run in CI, they need a database) ----
FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# A checkout on Windows may have CRLF line endings, which Linux cannot execute.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
# Dependencies first, so source changes do not download them again.
RUN ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -q -DskipTests -Djacoco.skip=true package && cp target/mealrelay-*.jar app.jar

# ---- Runtime stage: JRE only, no build tools, no root ----
FROM eclipse-temurin:25-jre
RUN useradd --system --create-home --uid 10001 mealrelay
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
USER mealrelay

# Production by default. Settings come from environment variables only (see docs/deployment.md); no .env file is
# copied into the image.
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD curl -fsS "http://localhost:${PORT:-8080}/health" || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
