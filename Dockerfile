FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
# Preserve dependency downloads across source edits and transient repository failures.
# Only the repository is cached; local Maven settings and credentials are not copied.
RUN --mount=type=cache,id=personaos-maven-repository,target=/root/.m2/repository \
    mvn -B package -DskipTests

FROM eclipse-temurin:17-jre-jammy
RUN groupadd --gid 10001 personaos && useradd --uid 10001 --gid personaos --create-home personaos \
    && mkdir -p /app/data/assets && chown -R personaos:personaos /app
WORKDIR /app
COPY --from=build /build/target/personaos-0.0.1-SNAPSHOT.jar app.jar
USER 10001:10001
EXPOSE 7824
ENTRYPOINT ["java","-jar","app.jar"]
