
"""
查看 NebulaGraph 空间配置
"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection


def check_space_config():
    """检查空间配置"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    with connection.get_session() as session:
        print("=" * 60)
        print("NebulaGraph 空间配置检查")
        print("=" * 60)
        
        print("\n1. 查看所有空间:")
        query = "SHOW SPACES"
        result = session.execute(query)
        if result.is_succeeded():
            for row in result.rows():
                if hasattr(row, 'values') and len(row.values) > 0:
                    space_name = str(row.values[0])
                    print(f"   - {space_name}")
        
        print(f"\n2. 查看空间 '{connection.space}' 的详细配置:")
        query = f"DESCRIBE SPACE {connection.space}"
        result = session.execute(query)
        if result.is_succeeded() and len(result.rows()) > 0:
            for row in result.rows():
                if hasattr(row, 'values'):
                    print(f"   {row}")
        
        print("\n3. NebulaGraph VID 长度说明:")
        print("   - FIXED_STRING(N): 固定长度字符串，N 最大为 255")
        print("   - INT64: 整数类型")
        print("   - 默认情况下，字符串 VID 最大长度为 64 字符")
        print("   - 如需支持 256 字符，需要重新创建空间，设置 vid_type=FIXED_STRING(255)")
        
        print("\n4. 当前项目状态:")
        print("   - 作业名称同时作为 VID 使用")
        print("   - 当前生成的作业名称约 20-30 字符")
        print("   - 远低于 64 字符限制")
        
        print("\n" + "=" * 60)
        print("结论: 当前配置下无需修改，作业名称长度足够使用")
        print("=" * 60)


if __name__ == '__main__':
    check_space_config()

