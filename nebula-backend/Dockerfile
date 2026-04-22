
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

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
