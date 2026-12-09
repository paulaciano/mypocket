# Build context: repository root (see compose.yaml).
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
# The Maven wrapper needs unzip to install the verified Maven distribution, and curl to download it.
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl unzip \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /workspace
# Maven and the dependencies get their own layer, rebuilt only when a pom changes: CI caches it, so
# it does not download from Maven Central on every build.
# Only this module's pom: its parent is Spring Boot's, so the root aggregator and the other service are not needed.
COPY mvnw ./
COPY .mvn .mvn
COPY services/fraud-detector/pom.xml services/fraud-detector/pom.xml
RUN ./mvnw -B -q -f services/fraud-detector/pom.xml dependency:go-offline
COPY services/fraud-detector/src services/fraud-detector/src
# Tests and checks run in CI before the image is built; here we only package, offline.
RUN ./mvnw -B -q -o -f services/fraud-detector/pom.xml package -DskipTests -Dspotless.check.skip=true -Djacoco.skip=true

FROM eclipse-temurin:25.0.5.1_2-jre-noble
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY --from=build /workspace/services/fraud-detector/target/fraud-detector-*.jar app.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
