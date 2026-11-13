# 数据初始化镜像：建图空间 -> 建 Schema -> 导入 mock 数据
# 基础镜像固定 3.10，与 offline_packages 里的 cp310 wheel 匹配
FROM python:3.10-slim

ARG PIP_INDEX_URL=https://pypi.tuna.tsinghua.edu.cn/simple

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    TZ=Asia/Shanghai

WORKDIR /app

# 优先用仓库自带的离线 wheel（无网也能装），失败再走 pip 源
COPY offline_packages ./offline_packages
RUN pip install --no-index --find-links=./offline_packages \
        nebula3-python==3.8.3 PyYAML==6.0.1 \
    || pip install --no-cache-dir -i "$PIP_INDEX_URL" \
        nebula3-python==3.8.3 PyYAML==6.0.1

COPY src ./src
COPY scripts ./scripts
COPY config ./config
COPY data ./data
COPY docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh

RUN chmod +x /usr/local/bin/docker-entrypoint.sh

ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
