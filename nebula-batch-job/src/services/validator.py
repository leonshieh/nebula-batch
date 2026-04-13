
"""
验证服务（优化版）
使用解耦的工具类和基类，减少代码冗余
"""

from src.models.base import COMMON_VALIDATION_QUERIES
from src.services.nebula_connection import NebulaConnection
from src.utils.value_parser import ValueParser
from src.utils.node_validator import NodeValidator


class JobValidator(NodeValidator):
    """作业节点验证器"""
    
    def __init__(self, session):
        super().__init__(
            session=session,
            tag_name='Job',
            fetch_fields=['job_name', 'script_name', 'status', 
                         't_minus_3_status', 't_minus_2_status', 
                         't_minus_1_status', 't_status', 'project_name'],
            display_fields=['job_name', 'script_name', 'status', 
                           't_minus_3_status', 't_minus_2_status', 
                           't_minus_1_status', 't_status', 'project_name'],
            display_title='作业节点'
        )
    
    def _display_node(self, index, props):
        print(f"  {index}. 作业名: {props['job_name']}, 脚本名: {props['script_name']}, 状态: {props['status']}")
        print(f"     T-3状态: {props['t_minus_3_status']}, T-2状态: {props['t_minus_2_status']}, "
              f"T-1状态: {props['t_minus_1_status']}, T状态: {props['t_status']}")
        print(f"     所属工程: {props['project_name']}")


class ProjectValidator(NodeValidator):
    """工程节点验证器"""
    
    def __init__(self, session):
        super().__init__(
            session=session,
            tag_name='Project',
            fetch_fields=['project_name', 'application_system'],
            display_fields=['project_name', 'application_system'],
            display_title='工程节点'
        )
    
    def _display_node(self, index, props):
        print(f"  {index}. 工程名: {props['project_name']}, 所属应用系统: {props['application_system']}")


class FileValidator(NodeValidator):
    """文件节点验证器"""
    
    def __init__(self, session):
        super().__init__(
            session=session,
            tag_name='File',
            fetch_fields=['file_path', 'file_type'],
            display_fields=['file_path', 'file_type'],
            display_title='文件节点'
        )
    
    def _display_node(self, index, props):
        print(f"  {index}. 文件路径: {props['file_path']}, 文件类型: {props['file_type']}")


class Validator:
    def __init__(self, config_path):
        self.connection = NebulaConnection(config_path)
    
    def _list_names(self, session, query):
        """
        列出标签或边类型
        
        Args:
            session: NebulaGraph 会话
            query: 查询语句
            
        Returns:
            list: 名称列表
        """
        result = session.execute(query)
        names = []
        
        if result.is_succeeded():
            for row in result.rows():
                if hasattr(row, 'values') and len(row.values) > 0:
                    name = ValueParser.parse_string(row.values[0], "")
                    if name:
                        names.append(name)
        
        return names
    
    def _validate_belongs_to_edges(self, session):
        """验证作业属于工程关系"""
        query = 'MATCH (s)-[r:BELONGS_TO]->(t) RETURN id(s), id(t)'
        result = session.execute(query)
        
        if not result.is_succeeded():
            return
        
        count = len(result.rows())
        print(f"作业属于工程关系数量: {count}")
        
        if count == 0:
            return
        
        print("前3个作业属于工程关系:")
        
        for i, row in enumerate(result.rows()[:3]):
            try:
                props = ValueParser.parse_row_values(
                    row, 
                    ['source_id', 'target_id'], 
                    ['', '']
                )
                
                source_id = props['source_id']
                target_id = props['target_id']
                
                job_name = self._fetch_single_property(session, 'Job', source_id, 'job_name')
                project_name = self._fetch_single_property(session, 'Project', target_id, 'project_name')
                
                print(f"  {i+1}. 作业 {job_name} 属于工程 {project_name}")
            except Exception as e:
                print(f"  {i+1}. 作业 未知 属于工程 未知, 错误: {e}")
    
    def _validate_depends_on_edges(self, session):
        """验证作业依赖关系"""
        query = 'MATCH (s)-[r:DEPENDS_ON_JOB]->(t) RETURN id(s), id(t), r.dependency_type, r.upstream_file_name, r.received_file_name'
        result = session.execute(query)
        
        if not result.is_succeeded():
            return
        
        count = len(result.rows())
        print(f"作业依赖关系数量: {count}")
        
        if count == 0:
            return
        
        print("作业依赖关系:")
        
        for i, row in enumerate(result.rows()):
            try:
                props = ValueParser.parse_row_values(
                    row, 
                    ['source_id', 'target_id', 'dependency_type', 'upstream_file_name', 'received_file_name'],
                    ['', '', '未知', '未知', '未知']
                )
                
                source_id = props['source_id']
                target_id = props['target_id']
                dependency_type = props['dependency_type']
                upstream_file_name = props['upstream_file_name']
                received_file_name = props['received_file_name']
                
                source_job_name = self._fetch_single_property(session, 'Job', source_id, 'job_name')
                target_job_name = self._fetch_single_property(session, 'Job', target_id, 'job_name')
                
                print(f"  {i+1}. 作业 {source_job_name} 依赖作业 {target_job_name} (类型: {dependency_type})")
                
                if (upstream_file_name and 
                    upstream_file_name != 'nan' and 
                    upstream_file_name != '未知' and 
                    upstream_file_name.strip() and 
                    not upstream_file_name.startswith('Value(')):
                    print(f"     上游下发文件: {upstream_file_name}, 接收文件: {received_file_name}")
            except Exception as e:
                import traceback
                print(f"  {i+1}. 作业 未知 依赖作业 未知, 错误: {e}")
                print(f"  堆栈信息: {traceback.format_exc()}")
    
    def _fetch_single_property(self, session, tag_name, node_id, property_name):
        """
        获取节点的单个属性
        
        Args:
            session: NebulaGraph 会话
            tag_name: 节点标签名
            node_id: 节点 ID
            property_name: 属性名
            
        Returns:
            str: 属性值
        """
        if not node_id:
            return "未知"
        
        query = f'FETCH PROP ON {tag_name} "{node_id}" YIELD {tag_name}.{property_name}'
        result = session.execute(query)
        
        if result.is_succeeded() and len(result.rows()) > 0:
            row = result.rows()[0]
            if hasattr(row, 'values') and len(row.values) > 0:
                return ValueParser.parse_string(row.values[0], "未知")
        
        return "未知"
    
    def validate(self):
        """验证数据导入结果"""
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过验证")
            return
        
        with self.connection.get_session() as session:
            try:
                self._display_config()
                self._check_space(session)
                
                if not self.connection.use_space(session):
                    print("无法使用空间，跳过验证")
                    return
                
                self._validate_nodes_and_edges(session)
                
                print("\n验证完成！")
                
            except Exception as e:
                print(f"验证时出错: {e}")
    
    def _display_config(self):
        """显示配置信息"""
        print("=== 配置信息 ===")
        print(f"NebulaGraph 主机: {self.connection.host}")
        print(f"NebulaGraph 端口: {self.connection.port}")
        print(f"用户名: {self.connection.username}")
        print(f"密码: {'*' * len(self.connection.password)}")
        print(f"空间: {self.connection.space}")
        print()
    
    def _check_space(self, session):
        """检查空间"""
        print("=== 检查空间 ===")
        result = session.execute(COMMON_VALIDATION_QUERIES['list_spaces'])
        print(f"查询结果状态: {result.is_succeeded()}")
        print(f"查询结果错误码: {result.error_code()}")
        print(f"查询结果错误信息: {result.error_msg()}")
        
        spaces = self._list_names(session, COMMON_VALIDATION_QUERIES['list_spaces'])
        print(f"可用空间: {spaces}")
        
        print(f"\n尝试使用空间 {self.connection.space}...")
        use_result = session.execute(COMMON_VALIDATION_QUERIES['use_space'].format(space=self.connection.space))
        print(f"USE 命令状态: {use_result.is_succeeded()}")
        print(f"USE 命令错误码: {use_result.error_code()}")
        print(f"USE 命令错误信息: {use_result.error_msg()}")
    
    def _validate_nodes_and_edges(self, session):
        """验证节点和边"""
        print("\n=== 验证导入结果 ===")
        
        tags = self._list_names(session, COMMON_VALIDATION_QUERIES['list_tags'])
        print(f"可用标签: {tags}")
        
        edges = self._list_names(session, COMMON_VALIDATION_QUERIES['list_edges'])
        print(f"可用边类型: {edges}")
        
        # 验证作业节点
        if any('Job' in str(tag) or 'job' in str(tag).lower() for tag in tags):
            job_validator = JobValidator(session)
            job_validator.validate(limit=3)
        
        # 验证工程节点
        if any('Project' in str(tag) or 'project' in str(tag).lower() for tag in tags):
            project_validator = ProjectValidator(session)
            project_validator.validate()
        
        # 验证文件节点
        if any('File' in str(tag) or 'file' in str(tag).lower() for tag in tags):
            file_validator = FileValidator(session)
            file_validator.validate()
        
        # 验证关系
        print("\n=== 验证关系 ===")
        self._validate_belongs_to_edges(session)
        self._validate_depends_on_edges(session)

