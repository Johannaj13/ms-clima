FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -DskipTests -B

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/ms-clima-*.jar app.jar
EXPOSE 9091
ENV TZ=America/Mexico_City
ENV JAVA_TOOL_OPTIONS="-XX:TieredStopAtLevel=1"
ENTRYPOINT ["java", "-jar", "app.jar"]