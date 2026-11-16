FROM maven:3.9-eclipse-temurin-17 AS builder

ARG HTTP_PROXY
ARG HTTPS_PROXY

WORKDIR /app

# 国内构建：Maven 走阿里云镜像（见 maven-settings.xml）
COPY maven-settings.xml ./settings.xml
COPY pom.xml .
RUN mvn -B -q -s /app/settings.xml dependency:go-offline || true

COPY src ./src

RUN if [ -n "$HTTP_PROXY" ]; then \
      mvn -B -s /app/settings.xml clean package -DskipTests \
        -Dhttp.proxyHost=$(echo $HTTP_PROXY | sed -n 's|.*://\([^:]*\):.*|\1|p') \
        -Dhttp.proxyPort=$(echo $HTTP_PROXY | sed -n 's|.*:\([0-9]*\).*|\1|p') \
        -Dhttps.proxyHost=$(echo $HTTPS_PROXY | sed -n 's|.*://\([^:]*\):.*|\1|p') \
        -Dhttps.proxyPort=$(echo $HTTPS_PROXY | sed -n 's|.*:\([0-9]*\).*|\1|p'); \
    else \
      mvn -B -s /app/settings.xml clean package -DskipTests; \
    fi

# 注意：eclipse-temurin:*-alpine 只有 amd64 一种架构，Apple Silicon / arm64 机器上
# 构建会报 "no match for platform in manifest"，故改用多架构的 jammy(Debian) 版本。
FROM eclipse-temurin:17-jre-jammy

# AWT 生成拓扑图图片需要字体与 fontconfig；apt 源换成国内镜像避免卡住
# （macOS 的 sed 与 GNU sed 语法不同，这里在容器内执行，用的是 GNU sed）
RUN set -eux; \
    for f in /etc/apt/sources.list /etc/apt/sources.list.d/*.list /etc/apt/sources.list.d/*.sources; do \
        [ -f "$f" ] || continue; \
        sed -i 's|http://archive.ubuntu.com/ubuntu|https://mirrors.aliyun.com/ubuntu|g; \
                s|http://security.ubuntu.com/ubuntu|https://mirrors.aliyun.com/ubuntu|g' "$f"; \
    done; \
    apt-get update; \
    apt-get install -y --no-install-recommends fontconfig fonts-dejavu-core tzdata; \
    rm -rf /var/lib/apt/lists/*; \
    ln -snf /usr/share/zoneinfo/Asia/Shanghai /etc/localtime; \
    echo "Asia/Shanghai" > /etc/timezone

WORKDIR /app

COPY --from=builder /app/target/*.jar app.jar

ENV JAVA_OPTS="-Xms256m -Xmx512m -XX:+UseG1GC -XX:MaxGCPauseMillis=100 -XX:+UseStringDeduplication -XX:MaxMetaspaceSize=128m -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai"

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
