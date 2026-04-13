
"""
简单的验证脚本，验证mock数据导入结果
"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection
from src.utils.value_parser import ValueParser


def validate_data():
    """验证导入的数据"""
    config_path = 'config/config.yaml'
    connection = NebulaConnection(config_path)
    
    if not connection.connection_pool:
        print("无法连接到 NebulaGraph")
        return
    
    print("=" * 60)
    print("验证 Mock 数据导入结果")
    print("=" * 60)
    
    try:
        with connection.get_session() as session:
            if not connection.use_space(session):
                print("使用空间失败")
                return
            
            print("\n正在查询数据统计...")
            
            counts = {}
            
            # 查询工程节点数量
            query = 'MATCH (p:project) RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['projects'] = ValueParser.parse_string(val, '0')
            else:
                counts['projects'] = '0'
            
            # 查询作业节点数量
            query = 'MATCH (j:job) RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['jobs'] = ValueParser.parse_string(val, '0')
            else:
                counts['jobs'] = '0'
            
            # 查询文件节点数量
            query = 'MATCH (f:file) RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['files'] = ValueParser.parse_string(val, '0')
            else:
                counts['files'] = '0'
            
            # 查询 BELONGS_TO 关系数量
            query = 'MATCH ()-[r:BELONGS_TO]->() RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['belongs_to'] = ValueParser.parse_string(val, '0')
            else:
                counts['belongs_to'] = '0'
            
            # 查询 DEPENDS_ON_JOB 关系数量
            query = 'MATCH ()-[r:DEPENDS_ON_JOB]->() RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['depends_on_job'] = ValueParser.parse_string(val, '0')
            else:
                counts['depends_on_job'] = '0'
            
            # 查询 INPUT_FILE 关系数量
            query = 'MATCH ()-[r:INPUT_FILE]->() RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['input_file'] = ValueParser.parse_string(val, '0')
            else:
                counts['input_file'] = '0'
            
            # 查询 OUTPUT_FILE 关系数量
            query = 'MATCH ()-[r:OUTPUT_FILE]->() RETURN count(*)'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                val = result.rows()[0].values[0]
                counts['output_file'] = ValueParser.parse_string(val, '0')
            else:
                counts['output_file'] = '0'
            
            # 显示结果
            print("\n导入统计:")
            print(f"   1. 工程节点: {counts['projects']}/4 个")
            print(f"   2. 作业节点: {counts['jobs']}/4000 个")
            print(f"   3. 文件节点: {counts['files']} 个")
            print(f"   4. BELONGS_TO 关系: {counts['belongs_to']}/4000 个")
            print(f"   5. DEPENDS_ON_JOB 关系: {counts['depends_on_job']}/4600 个")
            print(f"   6. INPUT_FILE 关系: {counts['input_file']} 个")
            print(f"   7. OUTPUT_FILE 关系: {counts['output_file']} 个")
            
            # 查询示例数据
            print("\n示例数据:")
            
            # 查询一个文件节点示例
            print("\n   文件节点示例:")
            query = 'MATCH (f:file) RETURN f.file_path, f.file_type LIMIT 3'
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                for i, row in enumerate(result.rows()):
                    file_path = ValueParser.parse_string(row.values[0], '')
                    file_type = ValueParser.parse_string(row.values[1], '')
                    print(f"     {i+1}. 文件: {file_path}, 类型: {file_type}")
            
            print("\n" + "=" * 60)
            print("验证完成！")
            
    except Exception as e:
        print(f"\n错误: {e}")
        import traceback
        traceback.print_exc()


if __name__ == '__main__':
    validate_data()

