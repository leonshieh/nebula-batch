#!/usr/bin/env python3
"""创建索引"""

import sys
import os
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def create_indices():
    """创建索引"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("创建 NebulaGraph 索引")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            indices = [
                ('job_name_index', 'CREATE TAG INDEX IF NOT EXISTS job_name_index ON job(job_name)'),
                ('project_name_index', 'CREATE TAG INDEX IF NOT EXISTS project_name_index ON project(project_name)'),
                ('file_path_index', 'CREATE TAG INDEX IF NOT EXISTS file_path_index ON file(file_path)'),
            ]
            
            for index_name, query in indices:
                print(f"\n创建索引: {index_name}")
                print(f"查询: {query}")
                result = session.execute(query)
                print(f"结果: {'成功' if result.is_succeeded() else '失败'}")
                if not result.is_succeeded() and hasattr(result, 'error_msg'):
                    print(f"错误信息: {result.error_msg()}")
            
            print("\n等待索引同步 (10秒)...")
            time.sleep(10)
            
            print("\n验证索引:")
            verify_query = 'SHOW TAG INDEXES'
            result = session.execute(verify_query)
            if result.is_succeeded():
                for row in result.rows():
                    print(f"  {row}")
            
    except Exception as e:
        print(f"创建索引出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)

if __name__ == "__main__":
    create_indices()
