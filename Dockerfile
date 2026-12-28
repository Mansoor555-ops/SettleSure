# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /app

COPY pom.xml .
COPY settlesure-bank/pom.xml settlesure-bank/
COPY simrail/pom.xml simrail/
COPY settlesure-oracle/pom.xml settlesure-oracle/

COPY settlesure-bank/src settlesure-bank/src
COPY simrail/src simrail/src
COPY settlesure-oracle/src settlesure-oracle/src

RUN mvn -pl settlesure-bank,simrail -am clean package -DskipTests -B

FROM eclipse-temurin:21-jre-alpine AS settlesure-bank
WORKDIR /app
COPY --from=build /app/settlesure-bank/target/settlesure-bank-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx384m", "-jar", "app.jar"]

FROM eclipse-temurin:21-jre-alpine AS simrail
WORKDIR /app
COPY --from=build /app/simrail/target/simrail-*.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-Xmx256m", "-jar", "app.jar"]
