FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --chmod=644 target/resolve-1.0.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
