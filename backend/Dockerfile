# Build context is the repository root (see docker/docker-compose.yml) so this
# can COPY both backend/ and the root-level database/ folder in one image.
#
# Builds with JDK 17, runs on JRE 17 - matches docs/technical-decisions.md's
# Java pin even though the generated project itself targets Spring Boot 4.2
# (3.2.x is no longer offered by start.spring.io; see that doc's correction note).
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY backend/pom.xml .
RUN mvn -q -B dependency:go-offline
COPY backend/src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /build/target/*.jar app.jar
COPY database/migrations /app/database/migrations
COPY database/seed /app/database/seed

# Run as an unprivileged user. /app/storage is the upload root; the compose volume
# (cheque_uploads) mounts here and inherits this ownership on first creation.
RUN addgroup -S app && adduser -S app -G app  && mkdir -p /app/storage && chown app:app /app/storage
USER app

EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD wget -qO- http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
