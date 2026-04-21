#!/usr/bin/env python3
"""调试数据导入"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection
from src.models.project_model import NODE_INSERT_TEMPLATE

def debug_import():
    """调试导入过程"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("调试数据导入")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            # 测试插入一个工程
            print("\n测试插入工程节点:")
            test_project = {
                'project_name': 'TEST_PROJECT',
                'application_system': '测试系统'
            }
            query = NODE_INSERT_TEMPLATE.format(**test_project)
            print(f"执行查询: {query}")
            
            result = session.execute(query)
            print(f"执行结果: {result.is_succeeded()}")
            
            if not result.is_succeeded() and hasattr(result, 'error_msg'):
                print(f"错误信息: {result.error_msg()}")
            
            # 立即查询看看有没有成功
            print("\n查询工程节点:")
            fetch_query = 'FETCH PROP ON project "TEST_PROJECT"'
            result = session.execute(fetch_query)
            print(f"执行结果: {result.is_succeeded()}")
            print(f"行数: {len(result.rows())}")
            if len(result.rows()) > 0:
                print(f"数据: {result.rows()[0]}")
            
    except Exception as e:
        print(f"调试过程出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)

if __name__ == "__main__":
    debug_import()
