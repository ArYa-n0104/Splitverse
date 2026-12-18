# syntax=docker/dockerfile:1
# Builds on amd64 and arm64 (for example an Oracle Cloud Ampere server): every base image below is published
# for both. Steps 1 and 2 make CPU-independent output (JavaScript and a .jar), so a cross build runs them natively.
# 1) Build the React app.
FROM --platform=$BUILDPLATFORM node:22-alpine AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN SPLITMINT_WEB_OUT=/web/dist npm run build

# 2) Build the Spring Boot jar with the web app inside it (same origin: no CORS, simple cookies).
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS api
WORKDIR /api
COPY backend/pom.xml ./
RUN mvn -q -B dependency:go-offline
COPY backend/src ./src
COPY --from=web /web/dist ./src/main/resources/static
RUN mvn -q -B package -DskipTests

# 3) Runtime: Ubuntu 24.04 JRE (glibc, which Tesseract needs), OS fixes applied at build time,
#    Tesseract for reading receipts on the server, non-root user, no build tools.
#    The jar is unpacked and a class-data-sharing archive is recorded from a trial start, which makes
#    every later start faster and lighter (it matters on small free servers that sleep and wake up).
FROM eclipse-temurin:21-jre-noble
RUN apt-get update \
 && apt-get upgrade -y \
 && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system splitmint && useradd --system --gid splitmint --home-dir /app --shell /usr/sbin/nologin splitmint \
 && mkdir -p /data/uploads && chown -R splitmint:splitmint /data
WORKDIR /app
COPY --from=api /api/target/splitmint-1.0.0.jar /tmp/splitmint.jar
# The trial start stops as soon as the app is wired up; it needs no database (Flyway is off and nothing connects).
RUN java -Djarmode=tools -jar /tmp/splitmint.jar extract --destination /app/release \
 && rm /tmp/splitmint.jar \
 && java -XX:ArchiveClassesAtExit=/app/release/app.jsa -Dspring.context.exit=onRefresh \
      -Dspring.flyway.enabled=false -Dspring.datasource.url=jdbc:postgresql://127.0.0.1:1/none -Dsplitmint.dev-mode=true \
      -jar /app/release/splitmint.jar > /dev/null \
 && test -s /app/release/app.jsa
USER splitmint
ENV UPLOAD_DIR=/data/uploads JAVA_OPTS="-XX:MaxRAMPercentage=75" OMP_THREAD_LIMIT=1
EXPOSE 8080
# The liveness address never touches the database, so a free database that sleeps when idle is left asleep.
HEALTHCHECK --interval=15s --timeout=3s --start-period=40s CMD curl -fsS http://localhost:${PORT:-8080}/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -XX:SharedArchiveFile=/app/release/app.jsa -Xlog:cds=off -Xlog:cds+dynamic=off -jar /app/release/splitmint.jar"]
