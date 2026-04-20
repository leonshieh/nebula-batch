#!/bin/bash

echo "=== 测试作业链路查询: job_A_cd_PRF_CS_101"
echo ""

curl -X POST "http://localhost:8080/api/jobs/trace" \
  -H "Content-Type: application/json" \
  -d '{"jobName":"job_A_cd_PRF_CS_101","projectName":"ENGINEER_A","upstreamMaxLength":5,"downstreamMaxLength":5}'

echo ""
echo ""
echo "=== 测试健康检查"
curl -s "http://localhost:8080/api/health"
echo ""
