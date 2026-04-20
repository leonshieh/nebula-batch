#!/usr/bin/env python3
import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), 'nebula-batch-job'))

from src.services.nebula_connection import NebulaConnection

def test_query():
    config_path = 'nebula-batch-job/config/config.yaml'
    conn = NebulaConnection(config_path)
    
    if not conn.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    with conn.get_session() as session:
        if not conn.use_space(session):
            print("使用空间失败")
            return
        
        print("=== 测试 1: MATCH (j:job) ===")
        query1 = 'MATCH (j:job) RETURN j.job_name, j.project_name LIMIT 10'
        print(f"执行查询: {query1}")
        result1 = session.execute(query1)
        if result1.is_succeeded():
            print(f"成功! 共 {len(result1.rows())} 条记录")
            for row in result1.rows():
                print(f"  {row}")
        else:
            print(f"失败: {result1.error_msg()}")
        
        print("\n=== 测试 2: MATCH (j:Job) ===")
        query2 = 'MATCH (j:Job) RETURN j.job_name, j.project_name LIMIT 10'
        print(f"执行查询: {query2}")
        result2 = session.execute(query2)
        if result2.is_succeeded():
            print(f"成功! 共 {len(result2.rows())} 条记录")
            for row in result2.rows():
                print(f"  {row}")
        else:
            print(f"失败: {result2.error_msg()}")
        
        print("\n=== 测试 3: 不带标签的 MATCH ===")
        query3 = 'MATCH (j) RETURN id(j) LIMIT 10'
        print(f"执行查询: {query3}")
        result3 = session.execute(query3)
        if result3.is_succeeded():
            print(f"成功! 共 {len(result3.rows())} 条记录")
            for row in result3.rows():
                print(f"  {row}")
        else:
            print(f"失败: {result3.error_msg()}")

if __name__ == '__main__':
    test_query()
