
#!/bin/bash
set -e

echo "==========================================="
echo "  Nebula 批量作业调度系统 - 快速启动"
echo "==========================================="
echo ""

# 检查 Docker 是否安装


# 询问 NebulaGraph 地址
read -p "请输入 NebulaGraph 主机地址 (默认: localhost): " nebula_host
nebula_host=${nebula_host:-localhost}

# 导出环境变量
export NEBULA_HOST=$nebula_host
echo "✓ 配置 NebulaGraph 地址: $nebula_host"
echo ""

# 启动服务
echo "正在启动服务..."
docker compose up -d --build

echo ""
echo "==========================================="
echo "  服务启动成功！"
echo "==========================================="
echo ""
echo "服务地址："
echo "  Frontend:  http://localhost"
echo "  Backend:   http://localhost:8080"
echo ""
echo "查看服务状态: docker compose ps"
echo "查看服务日志: docker compose logs -f"
echo ""
