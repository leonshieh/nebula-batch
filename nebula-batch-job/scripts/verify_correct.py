#!/usr/bin/env python3
"""使用正确的查询验证数据"""

import sys
import os
import csv

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def verify_correct():
    """正确验证"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("使用正确语法验证数据导入")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            print("\n1. 验证 PROJECT 节点:")
            query = 'FETCH PROP ON project "ENGINEER_A" YIELD project.project_name, project.application_system'
            result = session.execute(query)
            print(f"查询成功: {result.is_succeeded()}")
            if result.is_succeeded() and len(result.rows()) > 0:
                print(f"数据: {result.rows()[0]}")
            
            print("\n2. 验证 JOB 节点:")
            csv_file = '/home/joyce/workspace/nebula_graph_manager/nebula-batch-job/data/internal_jobs/ENGINEER_A_internal_jobs.csv'
            job_name = ""
            with open(csv_file, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    job_name = row['作业名称']
                    break
            
            query = f'FETCH PROP ON job "{job_name}" YIELD job.job_name, job.project_name, job.status'
            print(f"查询作业: {job_name}")
            result = session.execute(query)
            print(f"成功: {result.is_succeeded()}")
            if result.is_succeeded() and len(result.rows()) > 0:
                print(f"数据: {result.rows()[0]}")
            
            print("\n3. 验证 BELONGS_TO 关系:")
            query = f'GO FROM "{job_name}" OVER BELONGS_TO YIELD src(edge), dst(edge), edge_type(edge)'
            result = session.execute(query)
            print(f"查询成功: {result.is_succeeded()}")
            if result.is_succeeded() and len(result.rows()) > 0:
                print(f"关系: {result.rows()[0]}")
            
            print("\n4. 显示 TAG 和 EDGE:")
            print("\nTags:")
            result = session.execute('SHOW TAGS')
            if result.is_succeeded():
                for row in result.rows():
                    print(f"  {row}")
            
            print("\nEdges:")
            result = session.execute('SHOW EDGES')
            if result.is_succeeded():
                for row in result.rows():
                    print(f"  {row}")
            
    except Exception as e:
        print(f"验证出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)

if __name__ == "__main__":
    verify_correct()
