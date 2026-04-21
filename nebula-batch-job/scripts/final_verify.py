#!/usr/bin/env python3
"""最终验证数据导入"""

import sys
import os
import csv

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def final_verify():
    """最终验证"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("最终验证数据导入")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            print("\n1. 测试 FETCH 查询:")
            
            # 获取一个真实的作业名称
            csv_file = '/home/joyce/workspace/nebula_graph_manager/nebula-batch-job/data/internal_jobs/ENGINEER_A_internal_jobs.csv'
            job_name = ""
            with open(csv_file, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    job_name = row['作业名称']
                    break
            print(f"作业名称: {job_name}")
            
            query = f'FETCH PROP ON job "{job_name}"'
            print(f"查询: {query}")
            result = session.execute(query)
            print(f"成功: {result.is_succeeded()}")
            
            if result.is_succeeded():
                print(f"行数: {len(result.rows())}")
                if len(result.rows()) > 0:
                    for row in result.rows():
                        print(f"结果: {row}")
            else:
                if hasattr(result, 'error_msg'):
                    print(f"错误: {result.error_msg()}")
            
            print("\n2. 检查我们的导入脚本到底做了什么!")
            
    except Exception as e:
        print(f"验证出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)

if __name__ == "__main__":
    final_verify()
