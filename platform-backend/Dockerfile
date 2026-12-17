FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY format-rules/pom.xml ./format-rules/pom.xml
COPY backend/pom.xml ./backend/pom.xml
COPY platform-backend/pom.xml ./platform-backend/pom.xml
COPY format-rules/src ./format-rules/src
COPY platform-backend/src ./platform-backend/src
RUN --mount=type=cache,target=/root/.m2 mvn -B -pl platform-backend -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system platform && useradd --system --gid platform --home /app platform \
    && chown platform:platform /app
COPY --from=build /build/platform-backend/target/app.jar /app/app.jar
USER platform
EXPOSE 18099
HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD curl -fsS http://127.0.0.1:18099/api/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
