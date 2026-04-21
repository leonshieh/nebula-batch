#!/usr/bin/env python3
"""快速验证数据导入"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection

def validate_data():
    """验证导入的数据"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("快速验证数据导入结果")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            print("\n正在查询数据统计...")
            
            # 查询标签数量 - 使用 LOOKUP 方式
            queries = [
                ('工程节点', 'LOOKUP ON project'),
                ('作业节点', 'LOOKUP ON job'),
                ('文件节点', 'LOOKUP ON file'),
            ]
            
            for name, query in queries:
                try:
                    result = session.execute(query)
                    if result.is_succeeded():
                        count = len(result.rows()) if hasattr(result, 'rows') else 0
                        print(f"  {name}: {count} 个")
                    else:
                        print(f"  {name}: 查询失败")
                except Exception as e:
                    print(f"  {name}: 错误 - {e}")
            
            # 查询边数量
            edge_queries = [
                ('BELONGS_TO', 'GO FROM \"job_A_exp_PRF_CUS_1\" OVER BELONGS_TO'),
                ('DEPENDS_ON_JOB', 'GO FROM \"job_A_exp_PRF_CUS_1\" OVER DEPENDS_ON_JOB'),
            ]
            
            print("\n检查示例关系:")
            for name, query in edge_queries:
                try:
                    result = session.execute(query)
                    if result.is_succeeded():
                        print(f"  {name}: 关系存在")
                    else:
                        print(f"  {name}: 查询失败")
                except Exception as e:
                    print(f"  {name}: 错误 - {e}")
            
            # 简单查询一个工程
            print("\n示例工程数据:")
            try:
                query = 'FETCH PROP ON project \"ENGINEER_A\", \"ENGINEER_B\"'
                result = session.execute(query)
                if result.is_succeeded() and len(result.rows()) > 0:
                    for i, row in enumerate(result.rows()):
                        if hasattr(row, 'values'):
                            print(f"  工程 {i+1}: {row}")
            except Exception as e:
                print(f"  查询失败: {e}")
            
            # 简单查询一个作业
            print("\n示例作业数据:")
            try:
                query = 'FETCH PROP ON job \"job_A_exp_PRF_CUS_1\"'
                result = session.execute(query)
                if result.is_succeeded() and len(result.rows()) > 0:
                    for i, row in enumerate(result.rows()):
                        if hasattr(row, 'values'):
                            print(f"  作业 {i+1}: {row}")
            except Exception as e:
                print(f"  查询失败: {e}")
            
    except Exception as e:
        print(f"验证过程出错: {e}")
        import traceback
        traceback.print_exc()
    
    print("\n" + "=" * 60)
    print("验证完成!")
    print("=" * 60)

if __name__ == "__main__":
    validate_data()
