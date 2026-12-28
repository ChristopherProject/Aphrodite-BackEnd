# syntax=docker/dockerfile:1
FROM node:22-alpine AS video-client
WORKDIR /sdk
RUN npm install --ignore-scripts --no-audit --no-fund --no-save livekit-client@2.15.6 tweetnacl@1.0.3 qrcode-generator@1.4.4 jsqr@1.4.0

FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY src/main/ ./src/main/
COPY --from=video-client /sdk/node_modules/livekit-client/dist/livekit-client.umd.js src/main/resources/static/js/livekit-client.umd.js
COPY --from=video-client /sdk/node_modules/tweetnacl/nacl-fast.min.js /sdk/node_modules/qrcode-generator/qrcode.js /sdk/node_modules/jsqr/dist/jsQR.js src/main/resources/static/js/
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre-jammy
LABEL it.adrian.aphrodite.registration-policy="beta-v1"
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
