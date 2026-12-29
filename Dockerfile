FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY src ./src
RUN mvn --batch-mode --no-transfer-progress -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
ENV APP_DATA_DIR=/app/data
COPY --from=build /workspace/target/restaurant-ordering-1.0.0.jar /app/app.jar
EXPOSE 8091
VOLUME ["/app/data"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
