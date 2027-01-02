# Multi-stage, non-root Dockerfile for UpgradeGuard Backend (Java 21)
FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /app
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q -DskipTests package

FROM eclipse-temurin:21-jre-jammy AS runtime
RUN groupadd --system upgradeguard && useradd --system --gid upgradeguard --home-dir /app upgradeguard
WORKDIR /app
COPY --from=build /app/target/*.jar /app/upgradeguard.jar
RUN chown -R upgradeguard:upgradeguard /app
USER upgradeguard
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD sh -c 'if echo "${SPRING_PROFILES_ACTIVE:-api}" | grep -qw worker; then test -r /proc/1/cmdline; else curl -fsS http://localhost:${PORT:-8080}/actuator/health >/dev/null; fi'
ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/upgradeguard.jar"]
