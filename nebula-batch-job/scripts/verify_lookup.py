#!/usr/bin/env python3
"""使用 LOOKUP 验证数据"""

import sys
import os
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def verify_lookup():
    """验证数据"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("使用 LOOKUP 验证数据导入")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            print("\n等待数据同步...")
            time.sleep(5)
            
            # 查询项目
            print("\n1. 查询项目节点 (LOOKUP):")
            query = 'LOOKUP ON project YIELD id(vertex), project.project_name, project.application_system'
            print(f"执行查询: {query}")
            result = session.execute(query)
            if result.is_succeeded():
                print(f"成功, 行数: {len(result.rows())}")
                for i, row in enumerate(result.rows()):
                    if i < 5:  # 只显示前5个
                        print(f"  {i+1}. {row}")
            else:
                print(f"查询失败: {result.error_msg() if hasattr(result, 'error_msg') else '未知错误'}")
            
            # 查询作业
            print("\n2. 查询作业节点 (LOOKUP):")
            query = 'LOOKUP ON job YIELD id(vertex) LIMIT 10'
            result = session.execute(query)
            if result.is_succeeded():
                print(f"成功, 行数: {len(result.rows())}")
                for i, row in enumerate(result.rows()):
                    print(f"  {i+1}. {row}")
            else:
                print(f"查询失败")
            
            # 按项目查询作业
            print("\n3. 按项目查询作业 (LOOKUP WHERE):")
            project_name = 'ENGINEER_A'
            query = f'LOOKUP ON job WHERE job.project_name == "{project_name}" YIELD id(vertex) LIMIT 5'
            print(f"执行查询: {query}")
            result = session.execute(query)
            if result.is_succeeded():
                print(f"成功, 行数: {len(result.rows())}")
                for i, row in enumerate(result.rows()):
                    print(f"  {i+1}. {row}")
            else:
                print(f"查询失败")
            
    except Exception as e:
        print(f"验证过程出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)

if __name__ == "__main__":
    verify_lookup()
