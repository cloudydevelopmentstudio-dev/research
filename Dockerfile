FROM maven:3-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd -r app && mkdir /data && chown app /data
COPY --from=build /src/target/research.jar /app/research.jar
USER app
WORKDIR /data
ENTRYPOINT ["java", "-jar", "/app/research.jar"]
