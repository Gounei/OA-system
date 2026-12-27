FROM eclipse-temurin:21-jre-alpine
WORKDIR /opt/flowoa
COPY --chown=10001:10001 target/flowoa-1.0.0.jar ./app.jar
USER 10001:10001
EXPOSE 8090
ENTRYPOINT ["java","-XX:MaxRAMPercentage=70","-jar","app.jar"]
