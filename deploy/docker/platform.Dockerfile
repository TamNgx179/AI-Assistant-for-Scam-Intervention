# Platform image for both roles (api, worker). The Boot JAR is built on the dev machine
# (deploy/scripts/ship.sh); this image only copies it, so nothing is compiled on the server.
# The role is chosen with SPRING_PROFILES_ACTIVE; heap settings come from JAVA_TOOL_OPTIONS.
FROM eclipse-temurin:21-jre

RUN groupadd --system app && useradd --system --gid app --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
COPY --chown=app:app platform/platform.jar /app/platform.jar

# The JAR would otherwise look for ../../.env; configuration comes only from the environment.
ENV PLATFORM_ENV_FILE=/app/no-env-file
USER app
ENTRYPOINT ["java", "-jar", "/app/platform.jar"]
