FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN mkdir -p /data/backups && chown -R 10001:10001 /data /app
COPY --from=build /src/target/household.jar /app/household.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/household.jar"]
