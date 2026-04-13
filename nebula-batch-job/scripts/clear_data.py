
"""
清空 NebulaGraph 中的所有数据
"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection


def clear_data():
    """清空所有数据"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return False
    
    with connection.get_session() as session:
        try:
            if not connection.use_space(session):
                print(f"使用空间 {connection.space} 失败")
                return False
            
            print("开始清空数据...")
            
            # 删除边
            print("\n删除所有边...")
            queries = [
                'DELETE EDGE DEPENDS_ON_JOB *',
                'DELETE EDGE BELONGS_TO *',
                'DELETE EDGE DEPENDS_ON_FILE *',
                'DELETE EDGE OUTPUTS_FILE *'
            ]
            for query in queries:
                try:
                    result = session.execute(query)
                    print(f"执行: {query}... 状态: {result.is_succeeded()}")
                except Exception as e:
                    print(f"执行失败: {query}, 错误: {e}")
            
            # 删除节点
            print("\n删除所有节点...")
            queries = [
                'DELETE VERTEX *'
            ]
            for query in queries:
                try:
                    result = session.execute(query)
                    print(f"执行: {query}... 状态: {result.is_succeeded()}")
                except Exception as e:
                    print(f"执行失败: {query}, 错误: {e}")
            
            print("\n数据清空完成！")
            return True
            
        except Exception as e:
            print(f"清空数据时出错: {e}")
            return False


if __name__ == '__main__':
    clear_data()

