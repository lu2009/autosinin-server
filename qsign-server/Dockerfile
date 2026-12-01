# syntax=docker/dockerfile:1
# qsign-server: Unidbg-based Android signing service (internal only, port 8081)
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /build
COPY gradlew gradlew.bat settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY protocol-core protocol-core
COPY server server
COPY qsign-server qsign-server
RUN --mount=type=cache,target=/root/.gradle chmod +x gradlew && ./gradlew :qsign-server:installDist --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=builder /build/qsign-server/build/install/qsign-server /app
COPY data/qsign /app/data/qsign
RUN mkdir -p /app/data/qsign
EXPOSE 8081
ENV TZ=Asia/Shanghai \
    QSIGN_PORT=8081 \
    QSIGN_FEKIT_PATH=/app/data/qsign/libfekit.so \
    QSIGN_QSEC_PATH=/app/data/qsign/libQSec.so
ENTRYPOINT ["/app/bin/qsign-server"]
