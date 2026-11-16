
"""
重新创建 NebulaGraph schema
"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.schema_manager import SchemaManager


def recreate_schema():
    """重新创建schema"""
    config_path = 'config/config.yaml'
    manager = SchemaManager(config_path)
    
    print("删除旧schema...")
    manager.drop_schema()
    
    print("\n创建新schema...")
    manager.create_schema()
    
    print("\nSchema重新创建完成！")


if __name__ == '__main__':
    recreate_schema()

