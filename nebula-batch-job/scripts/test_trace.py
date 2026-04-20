#!/usr/bin/env python3

import requests
import sys
import json

def test_job_trace():
    base_url = "http://localhost:8080"
    job_name = "job_A_cd_PRF_CS_101"
    
    print(f"=== 测试作业链路查询: {job_name} ===\n")
    
    try:
        url = f"{base_url}/api/job/trace"
        params = {
            "jobName": job_name,
            "projectName": "ENGINEER_A",
            "upstreamMaxLength": 5,
            "downstreamMaxLength": 5
        }
        
        response = requests.get(url, params=params, timeout=60)
        
        print(f"HTTP 状态码: {response.status_code}")
        
        if response.status_code == 200:
            data = response.json()
            print("\n=== 响应数据 ===")
            print(json.dumps(data, indent=2, ensure_ascii=False))
            
            print(f"\n=== 统计 ===")
            print(f"上游路径数量: {data.get('upstreamPathCount', 0)}")
            print(f"下游路径数量: {data.get('downstreamPathCount', 0)}")
            
            if data.get('upstreamPaths'):
                print("\n=== 上游路径示例 ===")
                for i, path in enumerate(data['upstreamPaths'][:3]):
                    job_names = [job.get('jobName', 'N/A') for job in path]
                    print(f"路径 {i+1}: {' -> '.join(job_names)}")
            
            if data.get('downstreamPaths'):
                print("\n=== 下游路径示例 ===")
                for i, path in enumerate(data['downstreamPaths'][:3]):
                    job_names = [job.get('jobName', 'N/A') for job in path]
                    print(f"路径 {i+1}: {' -> '.join(job_names)}")
        else:
            print(f"\n错误响应: {response.text}")
            
    except Exception as e:
        print(f"\n异常: {str(e)}")
        import traceback
        traceback.print_exc()

if __name__ == "__main__":
    test_job_trace()
