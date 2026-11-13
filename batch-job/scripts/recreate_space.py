
"""
重新创建 NebulaGraph 空间，支持更长的 VID
"""

import sys
import os
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection


def recreate_space_with_longer_vid():
    """重新创建空间，设置 VID 为 FIXED_STRING(255)"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return False
    
    print("=" * 60)
    print("重新创建 NebulaGraph 空间")
    print("=" * 60)
    
    try:
        with connection.connection_pool.session_context(
            connection.username, 
            connection.password
        ) as session:
            
            print("\n步骤 1: 删除旧空间...")
            drop_query = f'DROP SPACE IF EXISTS {connection.space}'
            result = session.execute(drop_query)
            print(f"   执行: {drop_query}")
            print(f"   状态: {result.is_succeeded()}")
            if not result.is_succeeded():
                print(f"   错误: {result.error_msg() if hasattr(result, 'error_msg') else str(result)}")
            
            print("\n步骤 2: 等待 2 秒...")
            time.sleep(2)
            
            print("\n步骤 3: 创建新空间 (VID: FIXED_STRING(255))...")
            # 注意：charset / collate 在 NebulaGraph 3.x 已被移除，
            # 带上这两个参数会直接报 Unsupported option，导致建空间失败。
            create_query = f'''CREATE SPACE {connection.space}(
                partition_num=10,
                replica_factor=1,
                vid_type=FIXED_STRING(255)
            )'''
            result = session.execute(create_query)
            print(f"   执行: {create_query}")
            print(f"   状态: {result.is_succeeded()}")
            if not result.is_succeeded():
                print(f"   错误: {result.error_msg() if hasattr(result, 'error_msg') else str(result)}")
                return False
            
            print("\n步骤 4: 等待 Schema 同步 (10 秒)...")
            time.sleep(10)
            
            print("\n步骤 5: 验证新空间配置...")
            desc_query = f'DESCRIBE SPACE {connection.space}'
            result = session.execute(desc_query)
            if result.is_succeeded() and len(result.rows()) > 0:
                for row in result.rows():
                    print(f"   {row}")
            
            print("\n" + "=" * 60)
            print("空间重新创建成功！")
            print("=" * 60)
            print("\nVID 配置: FIXED_STRING(255)")
            print("最大 VID 长度: 255 字符")
            print("\n下一步操作:")
            print("1. 运行 'python scripts/recreate_schema.py' 重新创建 Schema")
            print("2. 运行 'python scripts/import_mock_data.py' 导入数据")
            
            return True
            
    except Exception as e:
        print(f"\n错误: {e}")
        return False


if __name__ == '__main__':
    success = recreate_space_with_longer_vid()
    sys.exit(0 if success else 1)

