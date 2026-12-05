FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
# Resolve dependencies in their own layer so source edits do not re-download them.
RUN mvn -B -DskipTests dependency:go-offline
COPY src src
RUN mvn -B -Dmaven.test.skip=true package
FROM eclipse-temurin:21.0.7_6-jre-jammy
WORKDIR /app
RUN groupadd --gid 10001 rcagent && useradd --uid 10001 --gid rcagent --no-create-home rcagent
COPY --from=build /build/target/rcagent-mock-0.0.1-SNAPSHOT.jar /app/app.jar
USER 10001:10001
EXPOSE 8091
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "/app/app.jar"]
