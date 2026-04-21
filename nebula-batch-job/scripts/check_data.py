#!/usr/bin/env python3
"""检查数据是否成功导入"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def check_data():
    """检查导入的数据"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("检查数据导入结果")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            # 简单查询 - FETCH PROP ON
            print("\n1. 检查工程节点:")
            project_ids = ['ENGINEER_A', 'ENGINEER_B', 'ENGINEER_C', 'ENGINEER_D']
            query = f'FETCH PROP ON project "{project_ids[0]}"'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                print("   工程节点存在!")
                for row in result.rows():
                    print(f"   {row}")
            else:
                print("   工程节点不存在或查询失败")
            
            # 查询一些作业
            print("\n2. 检查作业节点:")
            job_query = 'SHOW TAGS'
            result = session.execute(job_query)
            if result.is_succeeded():
                print("   标签列表:")
                for row in result.rows():
                    print(f"   {row}")
            
            print("\n3. 检查边类型:")
            edge_query = 'SHOW EDGES'
            result = session.execute(edge_query)
            if result.is_succeeded():
                print("   边类型列表:")
                for row in result.rows():
                    print(f"   {row}")
            
    except Exception as e:
        print(f"检查过程出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)
    print("检查完成!")
    print("=" * 60)

if __name__ == "__main__":
    check_data()
