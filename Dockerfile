# syntax=docker/dockerfile:1
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY src/main/ ./src/main/
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --user-group --home-dir /app aphrodite \
    && install -d -o aphrodite -g aphrodite -m 700 /app/local
WORKDIR /app
COPY --from=build /workspace/target/*.war ./aphrodite.war
ENV APHRODITE_PORT=8080
EXPOSE 8080
USER aphrodite
ENTRYPOINT ["java", "-jar", "/app/aphrodite.war"]
