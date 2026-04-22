
#!/bin/bash

echo "==========================================="
echo "  Nebula 批量作业调度系统 - 停止服务"
echo "==========================================="
echo ""

echo "正在停止服务..."
docker compose down

echo ""
echo "✓ 服务已停止"
echo ""
