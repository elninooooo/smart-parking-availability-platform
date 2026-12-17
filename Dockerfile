FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY target/parking.jar /app/parking.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=70","-jar","/app/parking.jar"]
