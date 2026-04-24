FROM maven:3.9-eclipse-temurin-17 AS builder

ARG HTTP_PROXY
ARG HTTPS_PROXY

WORKDIR /app

COPY pom.xml .
COPY src ./src

RUN if [ -n "$HTTP_PROXY" ]; then \
      mvn clean package -DskipTests \
        -Dhttp.proxyHost=$(echo $HTTP_PROXY | sed -n 's|.*://\([^:]*\):.*|\1|p') \
        -Dhttp.proxyPort=$(echo $HTTP_PROXY | sed -n 's|.*:\([0-9]*\).*|\1|p') \
        -Dhttps.proxyHost=$(echo $HTTPS_PROXY | sed -n 's|.*://\([^:]*\):.*|\1|p') \
        -Dhttps.proxyPort=$(echo $HTTPS_PROXY | sed -n 's|.*:\([0-9]*\).*|\1|p'); \
    else \
      mvn clean package -DskipTests; \
    fi

FROM eclipse-temurin:17-jre-alpine

WORKDIR /app

COPY --from=builder /app/target/*.jar app.jar

ENV JAVA_OPTS="-Xms256m -Xmx512m -XX:+UseG1GC -XX:MaxGCPauseMillis=100 -XX:+UseStringDeduplication -XX:MaxMetaspaceSize=128m"

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
