# 路径查询服务

import json
from src.services.nebula_connection import NebulaConnection

class PathQuery:
    def __init__(self, config_path):
        self.connection = NebulaConnection(config_path)
    
    def get_node_paths(self, node_id, max_depth=3):
        """
        查询某个节点的所有链路
        :param node_id: 节点ID
        :param max_depth: 最大深度
        :return: 链路列表，每个链路包含节点和边的信息
        """
        if not self.connection.connection_pool:
            return {"error": "未连接到 NebulaGraph"}
        
        paths = []
        
        with self.connection.get_session() as session:
            try:
                # 使用空间
                if not self.connection.use_space(session):
                    return {"error": f"使用空间 {self.connection.space} 失败"}
                
                # 1. 获取节点本身的信息
                node_info = self._get_node_info(session, node_id)
                if not node_info:
                    return {"error": f"节点 {node_id} 不存在"}
                
                # 2. 查询出边（从该节点出发的关系）
                outgoing_edges = self._get_outgoing_edges(session, node_id)
                for edge in outgoing_edges:
                    target_node_info = self._get_node_info(session, edge["target"])
                    if target_node_info:
                        path = {
                            "nodes": [node_info, target_node_info],
                            "edges": [edge],
                            "direction": "outgoing"
                        }
                        paths.append(path)
                
                # 3. 查询入边（指向该节点的关系）
                incoming_edges = self._get_incoming_edges(session, node_id)
                for edge in incoming_edges:
                    source_node_info = self._get_node_info(session, edge["source"])
                    if source_node_info:
                        path = {
                            "nodes": [source_node_info, node_info],
                            "edges": [edge],
                            "direction": "incoming"
                        }
                        paths.append(path)
                
                # 如果没有找到路径，返回空列表
                if not paths:
                    return {"paths": []}
                
                return {"paths": paths}
                
            except Exception as e:
                return {"error": str(e)}
    
    def _get_node_info(self, session, node_id):
        """
        获取节点信息
        :param session: 会话
        :param node_id: 节点ID
        :return: 节点信息
        """
        try:
            # 尝试获取Job节点
            query = f"FETCH PROP ON Job \"{node_id}\" YIELD Job.job_name, Job.project_name, Job.script_name, Job.status"
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                row = result.rows()[0]
                properties = {}
                if hasattr(row, 'values'):
                    if len(row.values) > 0:
                        value = row.values[0]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['job_name'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['job_name'] = str(value)
                    if len(row.values) > 1:
                        value = row.values[1]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['project_name'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['project_name'] = str(value)
                    if len(row.values) > 2:
                        value = row.values[2]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['script_name'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['script_name'] = str(value)
                    if len(row.values) > 3:
                        value = row.values[3]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['status'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['status'] = str(value)
                return {
                    "id": node_id,
                    "labels": ["Job"],
                    "properties": properties
                }
            
            # 尝试获取Project节点
            query = f"FETCH PROP ON Project \"{node_id}\" YIELD Project.project_name, Project.application_system"
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                row = result.rows()[0]
                properties = {}
                if hasattr(row, 'values'):
                    if len(row.values) > 0:
                        value = row.values[0]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['project_name'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['project_name'] = str(value)
                    if len(row.values) > 1:
                        value = row.values[1]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['application_system'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['application_system'] = str(value)
                return {
                    "id": node_id,
                    "labels": ["Project"],
                    "properties": properties
                }
            
            # 尝试获取File节点
            query = f"FETCH PROP ON File \"{node_id}\" YIELD File.file_path, File.file_type"
            result = session.execute(query)
            if result.is_succeeded() and len(result.rows()) > 0:
                row = result.rows()[0]
                properties = {}
                if hasattr(row, 'values'):
                    if len(row.values) > 0:
                        value = row.values[0]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['file_path'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['file_path'] = str(value)
                    if len(row.values) > 1:
                        value = row.values[1]
                        if hasattr(value, 'get_sVal') and value.get_sVal():
                            properties['file_type'] = value.get_sVal().decode('utf-8')
                        else:
                            properties['file_type'] = str(value)
                return {
                    "id": node_id,
                    "labels": ["File"],
                    "properties": properties
                }
            
            return None
        except Exception as e:
            print(f"获取节点信息时出错: {e}")
            return None
    
    def _get_outgoing_edges(self, session, node_id):
        """
        获取节点的出边
        :param session: 会话
        :param node_id: 节点ID
        :return: 出边列表
        """
        edges = []
        
        # 查询BELONGS_TO边
        query = f"MATCH (s)-[r:BELONGS_TO]->(t) WHERE id(s) == \"{node_id}\" RETURN id(t) as target"
        result = session.execute(query)
        if result.is_succeeded():
            for row in result.rows():
                try:
                    if hasattr(row, 'values') and len(row.values) > 0:
                        # 直接获取目标节点ID
                        target_value = row.values[0]
                        if hasattr(target_value, 'get_sVal') and target_value.get_sVal():
                            target = target_value.get_sVal().decode('utf-8')
                        else:
                            target = str(target_value)
                        edge = {
                            "type": "BELONGS_TO",
                            "source": node_id,
                            "target": target,
                            "properties": {}
                        }
                        edges.append(edge)
                except Exception as e:
                    print(f"解析BELONGS_TO边时出错: {e}")
        
        # 查询DEPENDS_ON_JOB边
        query = f"MATCH (s)-[r:DEPENDS_ON_JOB]->(t) WHERE id(s) == \"{node_id}\" RETURN id(t) as target, r.dependency_type, r.upstream_file_name, r.received_file_name"
        result = session.execute(query)
        if result.is_succeeded():
            for row in result.rows():
                try:
                    if hasattr(row, 'values') and len(row.values) > 0:
                        # 直接获取目标节点ID
                        target_value = row.values[0]
                        if hasattr(target_value, 'get_sVal') and target_value.get_sVal():
                            target = target_value.get_sVal().decode('utf-8')
                        else:
                            target = str(target_value)
                        
                        properties = {}
                        if len(row.values) > 1:
                            dep_type_value = row.values[1]
                            if hasattr(dep_type_value, 'get_sVal') and dep_type_value.get_sVal():
                                properties['dependency_type'] = dep_type_value.get_sVal().decode('utf-8')
                            else:
                                properties['dependency_type'] = str(dep_type_value)
                        if len(row.values) > 2:
                            upstream_value = row.values[2]
                            if hasattr(upstream_value, 'get_sVal') and upstream_value.get_sVal():
                                properties['upstream_file_name'] = upstream_value.get_sVal().decode('utf-8')
                            else:
                                properties['upstream_file_name'] = str(upstream_value)
                        if len(row.values) > 3:
                            received_value = row.values[3]
                            if hasattr(received_value, 'get_sVal') and received_value.get_sVal():
                                properties['received_file_name'] = received_value.get_sVal().decode('utf-8')
                            else:
                                properties['received_file_name'] = str(received_value)
                        
                        edge = {
                            "type": "DEPENDS_ON_JOB",
                            "source": node_id,
                            "target": target,
                            "properties": properties
                        }
                        edges.append(edge)
                except Exception as e:
                    print(f"解析DEPENDS_ON_JOB边时出错: {e}")
        
        return edges
    
    def _get_incoming_edges(self, session, node_id):
        """
        获取节点的入边
        :param session: 会话
        :param node_id: 节点ID
        :return: 入边列表
        """
        edges = []
        
        # 查询BELONGS_TO边
        query = f"MATCH (s)-[r:BELONGS_TO]->(t) WHERE id(t) == \"{node_id}\" RETURN id(s) as source"
        result = session.execute(query)
        if result.is_succeeded():
            for row in result.rows():
                try:
                    if hasattr(row, 'values') and len(row.values) > 0:
                        # 直接获取源节点ID
                        source_value = row.values[0]
                        if hasattr(source_value, 'get_sVal') and source_value.get_sVal():
                            source = source_value.get_sVal().decode('utf-8')
                        else:
                            source = str(source_value)
                        edge = {
                            "type": "BELONGS_TO",
                            "source": source,
                            "target": node_id,
                            "properties": {}
                        }
                        edges.append(edge)
                except Exception as e:
                    print(f"解析BELONGS_TO边时出错: {e}")
        
        # 查询DEPENDS_ON_JOB边
        query = f"MATCH (s)-[r:DEPENDS_ON_JOB]->(t) WHERE id(t) == \"{node_id}\" RETURN id(s) as source, r.dependency_type, r.upstream_file_name, r.received_file_name"
        result = session.execute(query)
        if result.is_succeeded():
            for row in result.rows():
                try:
                    if hasattr(row, 'values') and len(row.values) > 0:
                        # 直接获取源节点ID
                        source_value = row.values[0]
                        if hasattr(source_value, 'get_sVal') and source_value.get_sVal():
                            source = source_value.get_sVal().decode('utf-8')
                        else:
                            source = str(source_value)
                        
                        properties = {}
                        if len(row.values) > 1:
                            dep_type_value = row.values[1]
                            if hasattr(dep_type_value, 'get_sVal') and dep_type_value.get_sVal():
                                properties['dependency_type'] = dep_type_value.get_sVal().decode('utf-8')
                            else:
                                properties['dependency_type'] = str(dep_type_value)
                        if len(row.values) > 2:
                            upstream_value = row.values[2]
                            if hasattr(upstream_value, 'get_sVal') and upstream_value.get_sVal():
                                properties['upstream_file_name'] = upstream_value.get_sVal().decode('utf-8')
                            else:
                                properties['upstream_file_name'] = str(upstream_value)
                        if len(row.values) > 3:
                            received_value = row.values[3]
                            if hasattr(received_value, 'get_sVal') and received_value.get_sVal():
                                properties['received_file_name'] = received_value.get_sVal().decode('utf-8')
                            else:
                                properties['received_file_name'] = str(received_value)
                        
                        edge = {
                            "type": "DEPENDS_ON_JOB",
                            "source": source,
                            "target": node_id,
                            "properties": properties
                        }
                        edges.append(edge)
                except Exception as e:
                    print(f"解析DEPENDS_ON_JOB边时出错: {e}")
        
        return edges
