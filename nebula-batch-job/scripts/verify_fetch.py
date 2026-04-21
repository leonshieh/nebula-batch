#!/usr/bin/env python3
"""使用 FETCH 验证数据"""

import sys
import os
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def verify_fetch():
    """验证数据"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("使用 FETCH 验证数据导入")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            print("\n测试 FETCH 查询:")
            
            # 测试项目
            project_ids = ['ENGINEER_A', 'ENGINEER_B', 'ENGINEER_C', 'ENGINEER_D']
            for proj_id in project_ids[:2]:
                query = f'FETCH PROP ON project "{proj_id}"'
                print(f"\n查询: {query}")
                result = session.execute(query)
                print(f"成功: {result.is_succeeded()}")
                if result.is_succeeded() and len(result.rows()) > 0:
                    print(f"数据: {result.rows()[0]}")
            
            # 测试作业（从CSV中找一个）
            print("\n\n查看一个作业CSV文件的样例:")
            csv_file = '/home/joyce/workspace/nebula_graph_manager/nebula-batch-job/data/internal_jobs/ENGINEER_A_internal_jobs.csv'
            with open(csv_file, 'r', encoding='utf-8') as f:
                lines = f.readlines()
                if len(lines) > 1:
                    job_name = lines[1].split(',')[0]  # 取第一行的作业名称
                    print(f"作业名称: {job_name}")
                    
                    query = f'FETCH PROP ON job "{job_name}"'
                    print(f"查询: {query}")
                    result = session.execute(query)
                    print(f"成功: {result.is_succeeded()}")
                    if result.is_succeeded() and len(result.rows()) > 0:
                        print(f"数据: {result.rows()[0]}")
            
            # 测试 GO 查询
            print("\n\n测试 GO 查询:")
            if 'job_name' in locals():
                go_query = f'GO FROM "{job_name}" OVER BELONGS_TO'
                print(f"查询: {go_query}")
                result = session.execute(go_query)
                print(f"成功: {result.is_succeeded()}")
                if result.is_succeeded() and len(result.rows()) > 0:
                    print(f"结果: {result.rows()}")
            
    except Exception as e:
        print(f"验证过程出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)

if __name__ == "__main__":
    verify_fetch()
