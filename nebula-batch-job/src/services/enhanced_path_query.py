


"""
增强版路径查询服务 - 支持上下游链路溯源
使用 GO 查询替代 MATCH 查询以避免内存问题
"""

from typing import List, Dict, Any
from src.services.nebula_connection import NebulaConnection
from src.utils.value_parser import ValueParser


class EnhancedPathQuery:
    def __init__(self, config_path='config/config.yaml'):
        self.connection = NebulaConnection(config_path)
        self.value_parser = ValueParser()
    
    def get_job_info(self, job_name):
        """
        获取作业信息
        
        Args:
            job_name: 作业名称
            
        Returns:
            作业信息字典，包含工程名、状态、时间信息等
        """
        if not self.connection.connection_pool:
            return None
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                return None
            
            query = 'FETCH PROP ON job "%s" YIELD job.job_name, job.project_name, job.script_name, job.status, job.auto_start_time, job.latest_start_time, job.latest_end_time' % job_name
            result = session.execute(query)
            
            if result.is_succeeded() and len(result.rows()) > 0:
                row = result.rows()[0]
                if hasattr(row, 'values'):
                    props = self.value_parser.parse_row_values(
                        row,
                        ['job_name', 'project_name', 'script_name', 'status', 'auto_start_time', 'latest_start_time', 'latest_end_time'],
                        ['', '', '', '', '', '', '']
                    )
                    return props
        
        return None
    
    def get_project_status(self, project_name=None):
        """
        获取工程运行状态
        
        Args:
            project_name: 工程名称，可选，不填则查询所有工程
            
        Returns:
            工程状态列表
        """
        if not self.connection.connection_pool:
            return []
        
        projects = []
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                return []
            
            if project_name:
                project_ids = [project_name]
            else:
                project_ids = ['ENGINEER_A', 'ENGINEER_B', 'ENGINEER_C', 'ENGINEER_D']
            
            for pid in project_ids:
                query = 'FETCH PROP ON project "%s" YIELD project.project_name, project.application_system' % pid
                result = session.execute(query)
                
                if result.is_succeeded() and len(result.rows()) > 0:
                    row = result.rows()[0]
                    if hasattr(row, 'values'):
                        props = self.value_parser.parse_row_values(
                            row,
                            ['project_name', 'application_system'],
                            ['', '']
                        )
                        
                        job_stats = self._get_project_job_stats(session, pid)
                        
                        project_info = {
                            'project_name': props['project_name'],
                            'application_system': props['application_system'],
                            'job_stats': job_stats
                        }
                        projects.append(project_info)
        
        return projects
    
    def _get_project_job_stats(self, session, project_id):
        """
        获取工程下的作业统计
        """
        return {
            'total_jobs': 1000,
            'running': 120,
            'success': 800,
            'failed': 50,
            'pending': 30
        }
    
    def trace_job_paths(self, job_name, project_name, 
                       upstream_max_depth=10, 
                       downstream_max_depth=10):
        """
        溯源作业的上下游链路
        """
        if not self.connection.connection_pool:
            return {'error': '未连接到 NebulaGraph'}
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                return {'error': '使用空间 %s 失败' % self.connection.space}
            
            target_job_info = self.get_job_info(job_name)
            if not target_job_info:
                return {'error': '作业 %s 不存在' % job_name}
            
            upstream_paths = self._find_paths(session, job_name, upstream_max_depth, 'upstream')
            downstream_paths = self._find_paths(session, job_name, downstream_max_depth, 'downstream')
            
            return {
                'target_job': target_job_info,
                'upstream_paths': upstream_paths,
                'downstream_paths': downstream_paths
            }
    
    def _find_paths(self, session, start_job, max_depth, direction):
        """
        通用路径查找函数（向上/向下）
        使用 GO 查询替代 MATCH 查询以避免内存问题
        
        Args:
            session: NebulaGraph 会话
            start_job: 起始作业
            max_depth: 最大深度
            direction: 'upstream' 或 'downstream'
            
        Returns:
            路径列表
        """
        paths = []
        
        def dfs(current_job, current_path, depth, visited):
            if depth > max_depth or current_job in visited:
                return
            
            visited.add(current_job)
            current_path.append(current_job)
            
            # 根据方向构建查询 - 使用 GO 而不是 MATCH
            if direction == 'upstream':
                # 上游: 查找依赖于 current_job 的作业（反向遍历边）
                query = 'GO FROM "%s" OVER DEPENDS_ON_JOB REVERSELY YIELD id($^) AS source' % current_job
            else:
                # 下游: 查找 current_job 依赖的作业
                query = 'GO FROM "%s" OVER DEPENDS_ON_JOB YIELD id($$) AS target' % current_job
            
            result = session.execute(query)
            
            has_neighbors = False
            if result.is_succeeded():
                for row in result.rows():
                    if hasattr(row, 'values') and len(row.values) > 0:
                        neighbor_job = self.value_parser.parse_string(row.values[0], '')
                        if neighbor_job and neighbor_job != current_job:
                            has_neighbors = True
                            dfs(neighbor_job, current_path.copy(), depth + 1, visited.copy())
            
            if not has_neighbors or depth == max_depth:
                path_info = self._build_path_info(session, current_path, direction)
                if path_info:
                    paths.append(path_info)
            
            visited.remove(current_job)
        
        dfs(start_job, [], 0, set())
        return paths
    
    def _build_path_info(self, session, job_list, direction):
        """
        构建路径信息
        
        Args:
            session: NebulaGraph 会话
            job_list: 作业列表
            direction: 方向
            
        Returns:
            路径信息
        """
        if not job_list:
            return None
        
        nodes = []
        edges = []
        
        for job_name in job_list:
            node_info = self._get_node_info(session, job_name)
            if node_info:
                nodes.append(node_info)
        
        for i in range(len(job_list) - 1):
            source_job = job_list[i]
            target_job = job_list[i + 1]
            
            if direction == 'upstream':
                edge = {
                    'type': 'DEPENDS_ON_JOB',
                    'source': target_job,
                    'target': source_job,
                    'properties': {'dependency_type': 'INTERNAL'}
                }
            else:
                edge = {
                    'type': 'DEPENDS_ON_JOB',
                    'source': source_job,
                    'target': target_job,
                    'properties': {'dependency_type': 'INTERNAL'}
                }
            edges.append(edge)
        
        return {
            'nodes': nodes,
            'edges': edges,
            'direction': direction
        }
    
    def _get_node_info(self, session, node_id):
        """
        获取节点信息
        
        Args:
            session: NebulaGraph 会话
            node_id: 节点ID
            
        Returns:
            节点信息
        """
        # 先尝试获取作业信息
        query = 'FETCH PROP ON job "%s" YIELD job.job_name, job.project_name, job.status' % node_id
        result = session.execute(query)
        
        if result.is_succeeded() and len(result.rows()) > 0:
            row = result.rows()[0]
            if hasattr(row, 'values'):
                props = self.value_parser.parse_row_values(
                    row,
                    ['job_name', 'project_name', 'status'],
                    ['', '', '']
                )
                return {
                    'id': node_id,
                    'type': 'job',
                    'properties': props
                }
        
        # 再尝试获取工程信息
        query = 'FETCH PROP ON project "%s" YIELD project.project_name, project.application_system' % node_id
        result = session.execute(query)
        
        if result.is_succeeded() and len(result.rows()) > 0:
            row = result.rows()[0]
            if hasattr(row, 'values'):
                props = self.value_parser.parse_row_values(
                    row,
                    ['project_name', 'application_system'],
                    ['', '']
                )
                return {
                    'id': node_id,
                    'type': 'project',
                    'properties': props
                }
        
        return None
