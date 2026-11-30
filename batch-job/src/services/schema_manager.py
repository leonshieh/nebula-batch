
# 模式管理服务

import time
from src.models.job_model import TAG_CREATION_QUERY as JOB_TAG_CREATION_QUERY
from src.models.job_model import INDEX_CREATION_QUERY as JOB_INDEX_CREATION_QUERY
from src.models.job_model import PROJECT_NAME_INDEX_CREATION_QUERY as JOB_PROJECT_NAME_INDEX_CREATION_QUERY
from src.models.project_model import TAG_CREATION_QUERY as PROJECT_TAG_CREATION_QUERY
from src.models.project_model import INDEX_CREATION_QUERY as PROJECT_INDEX_CREATION_QUERY
from src.models.file_model import TAG_CREATION_QUERY as FILE_TAG_CREATION_QUERY
from src.models.file_model import INDEX_CREATION_QUERY as FILE_INDEX_CREATION_QUERY
from src.models.edge_model import EDGE_CREATION_QUERIES
from src.models.edge_model import EDGE_INDEX_CREATION_QUERIES
from src.services.nebula_connection import NebulaConnection


class SchemaManager:
    def __init__(self, config_path):
        self.connection = NebulaConnection(config_path)
        self.tag_definitions = [
            ('Job', JOB_TAG_CREATION_QUERY),
            ('Project', PROJECT_TAG_CREATION_QUERY),
            ('File', FILE_TAG_CREATION_QUERY)
        ]
        self.index_definitions = [
            ('Job', JOB_INDEX_CREATION_QUERY),
            ('Job-ProjectName', JOB_PROJECT_NAME_INDEX_CREATION_QUERY),
            ('Project', PROJECT_INDEX_CREATION_QUERY),
            ('File', FILE_INDEX_CREATION_QUERY)
        ]
        self.edge_index_definitions = [
            (name, query) for name, query in EDGE_INDEX_CREATION_QUERIES.items()
        ]
        self.tag_names = ['job', 'project', 'file']
        self.index_names = ['job_name_index', 'job_project_name_index', 'project_name_index', 'file_name_index']
        self.edge_index_names = list(EDGE_INDEX_CREATION_QUERIES.keys())
        self.edge_names = ['BELONGS_TO', 'DEPENDS_ON_JOB', 'INPUT_FILE', 'OUTPUT_FILE']

    def wait_for_hosts_online(self, timeout=60, interval=2):
        """等待所有存储节点 ONLINE 后再执行建 Schema / 重建索引。

        建 Schema 后需要 REBUILD INDEX，若存储节点尚未就绪会失败。
        这里先轮询 SHOW HOSTS STORAGE，确认全部 ONLINE 再继续。

        Args:
            timeout: 最长等待秒数
            interval: 轮询间隔秒数

        Returns:
            bool: True 表示全部存储节点 ONLINE；False 表示超时仍有未就绪节点
        """
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过节点就绪检查")
            return False

        with self.connection.get_session() as session:
            deadline = time.time() + timeout
            online, total = 0, 0
            while True:
                result = session.execute('SHOW HOSTS STORAGE')
                if result.is_succeeded() and len(result.rows()) > 0:
                    total = len(result.rows())
                    online = 0
                    for row in result.rows():
                        # SHOW HOSTS STORAGE: [Host, Port, Status, Role, Git, Version]
                        status = row.values[2].get_sVal()
                        if isinstance(status, bytes):
                            status = status.decode('utf-8', errors='ignore')
                        if status == 'ONLINE':
                            online += 1
                    if online == total:
                        print(f"存储节点已全部 ONLINE（{online}/{total}），开始执行")
                        return True
                    print(f"存储节点就绪中：{online}/{total} ONLINE，{interval}s 后重试...")
                else:
                    print("SHOW HOSTS STORAGE 暂不可用，等待...")

                if time.time() >= deadline:
                    print(f"超时（{timeout}s）：存储节点未全部 ONLINE（{online}/{total}），继续执行可能失败")
                    return False
                time.sleep(interval)

    def create_schema(self):
        """创建数据库模式"""
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过模式创建")
            return False

        # 先确认存储节点全部 ONLINE，避免建 Schema / 重建索引时因集群未就绪而失败
        print("\n检查存储节点就绪状态...")
        if not self.wait_for_hosts_online():
            print("存储节点未全部就绪，终止建 Schema（避免重建索引失败）")
            return False

        with self.connection.get_session() as session:
            try:
                if not self.connection.use_space(session):
                    print(f"使用空间 {self.connection.space} 失败")
                    return False
                
                # 创建标签
                print("\n创建标签...")
                self._execute_queries(session, self.tag_definitions, '标签')
                print("标签创建成功")
                
                # 等待 schema 同步
                print("\n等待 Schema 同步（5秒）...")
                time.sleep(5)
                
                # 创建边类型
                print("\n创建边类型...")
                self._execute_edge_queries(session, EDGE_CREATION_QUERIES)
                print("边类型创建成功")
                
                # 创建索引
                print("\n创建标签索引...")
                self._execute_queries(session, self.index_definitions, '索引')
                print("标签索引创建成功")
                
                # 创建边索引
                print("\n创建边索引...")
                self._execute_queries(session, self.edge_index_definitions, '边索引')
                print("边索引创建成功")
                
                # 重建标签索引
                # 注意：CREATE INDEX 后索引需异步传播到 storaged，传播到位前 REBUILD 会报
                # "Index not found in space"（storaged 侧 E_INDEX_NOT_FOUND），故带重试。
                print("\n重建标签索引...")
                for index_name in self.index_names:
                    self._rebuild_index_with_retry(session, 'TAG', index_name)

                # 重建边索引
                print("\n重建边索引...")
                for index_name in self.edge_index_names:
                    self._rebuild_index_with_retry(session, 'EDGE', index_name)

                # 再次等待同步
                print("\n再次等待 Schema 同步（3秒）...")
                time.sleep(3)

                return True
            except Exception as e:
                print(f"创建模式时出错: {e}")
                return False

    def _rebuild_index_with_retry(self, session, index_type, index_name, timeout=30, interval=2):
        """重建索引，带重试。

        CREATE INDEX 后索引需异步传播到 storaged，传播到位前 REBUILD 会报
        "Index not found in space"（storaged 侧 E_INDEX_NOT_FOUND）。这里失败则等待重试。

        Args:
            session: NebulaGraph 会话
            index_type: TAG 或 EDGE
            index_name: 索引名
            timeout: 单个索引最长重试秒数
            interval: 重试间隔秒数

        Returns:
            bool: True 表示重建成功
        """
        query = f'REBUILD {index_type} INDEX {index_name}'
        deadline = time.time() + timeout
        while True:
            result = session.execute(query)
            if result.is_succeeded():
                print(f"重建{index_type}索引 {index_name}... 状态: True")
                return True
            error = result.error_msg() if hasattr(result, 'error_msg') else str(result)
            print(f"重建{index_type}索引 {index_name}... 状态: False（{error}），{interval}s 后重试...")
            if time.time() >= deadline:
                print(f"  错误: {error}")
                return False
            time.sleep(interval)

    def drop_schema(self):
        """删除数据库模式"""
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过热模式删除")
            return False
        
        with self.connection.get_session() as session:
            try:
                if not self.connection.use_space(session):
                    print(f"使用空间 {self.connection.space} 失败")
                    return False
                
                # 删除索引
                print("\n删除标签索引...")
                self._execute_drop_queries(session, self.index_names, 'TAG INDEX')
                
                # 删除边索引
                print("\n删除边索引...")
                self._execute_drop_queries(session, self.edge_index_names, 'EDGE INDEX')
                
                # 索引删除是异步的，等待其生效，否则删标签/边会报 "Related index exists"
                print("\n等待索引删除生效（3秒）...")
                time.sleep(3)
                
                # 删除边类型
                print("\n删除边类型...")
                self._execute_drop_queries(session, self.edge_names, 'EDGE')
                
                # 删除标签
                print("\n删除标签...")
                self._execute_drop_queries(session, self.tag_names, 'TAG')
                
                print("模式删除成功")
                return True
            except Exception as e:
                print(f"删除模式时出错: {e}")
                return False
    
    def _execute_queries(self, session, query_list, item_type):
        """执行多个查询
        
        Args:
            session: NebulaGraph 会话
            query_list: 查询列表，格式为 [(名称, 查询语句), ...]
            item_type: 项目类型描述
        """
        for name, query in query_list:
            print(f"执行{name}{item_type}创建命令")
            result = session.execute(query)
            status = result.is_succeeded()
            print(f"{name}{item_type}创建状态: {status}")
            if not status and hasattr(result, 'error_msg'):
                print(f"错误信息: {result.error_msg()}")
    
    def _execute_edge_queries(self, session, edge_queries):
        """执行边类型创建查询
        
        Args:
            session: NebulaGraph 会话
            edge_queries: 边查询字典
        """
        for edge_name, query in edge_queries.items():
            result = session.execute(query)
            print(f"执行 {edge_name} 边类型创建... 状态: {result.is_succeeded()}")
    
    def _execute_drop_queries(self, session, items, item_type):
        """执行删除查询
        
        Args:
            session: NebulaGraph 会话
            items: 要删除的项目列表
            item_type: 项目类型 (TAG, EDGE, TAG INDEX, EDGE INDEX)
        """
        for item in items:
            if item_type == 'TAG INDEX':
                query = f'DROP TAG INDEX IF EXISTS {item}'
            elif item_type == 'EDGE INDEX':
                query = f'DROP EDGE INDEX IF EXISTS {item}'
            else:
                query = f'DROP {item_type} IF EXISTS {item}'
            
            result = session.execute(query)
            print(f"执行 {query}... 状态: {result.is_succeeded()}")

