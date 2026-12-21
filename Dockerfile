# FlashForge backend image. Build from the repository root: docker build -t flashforge .

FROM eclipse-temurin:25-jdk AS build
WORKDIR /build
# mvnw needs unzip: without it the wrapper downloads the tar.gz, which fails the pinned zip checksum.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*

# Dependencies first, so that source changes do not invalidate their layer.
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN sh mvnw -B -q dependency:go-offline

COPY backend/src src
# Tests need a Docker daemon (Testcontainers), so they run in CI before the image is built.
RUN sh mvnw -B -q package -DskipTests \
    && cp target/flashforge-backend-*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN groupadd --system flashforge && useradd --system --gid flashforge flashforge

COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./

USER flashforge
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
