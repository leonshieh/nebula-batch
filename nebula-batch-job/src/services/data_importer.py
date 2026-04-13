# 数据导入服务

import pandas as pd
from src.models.job_model import NODE_INSERT_TEMPLATE as JOB_NODE_INSERT_TEMPLATE
from src.models.project_model import NODE_INSERT_TEMPLATE as PROJECT_NODE_INSERT_TEMPLATE
from src.models.file_model import NODE_INSERT_TEMPLATE as FILE_NODE_INSERT_TEMPLATE
from src.models.edge_model import EDGE_INSERT_TEMPLATES
from src.models.base import DATA_FILES
from src.services.nebula_connection import NebulaConnection
from src.services.data_cleaner import DataCleaner

class DataImporter:
    def __init__(self, config_path):
        self.connection = NebulaConnection(config_path)
        self.cleaner = DataCleaner()
    
    def load_data(self):
        """
        加载数据
        :return: 数据字典
        """
        data = {}
        
        # 加载作业数据
        try:
            jobs_df = pd.read_csv(DATA_FILES['jobs'])
            data['jobs'] = self.cleaner.clean_jobs_data(jobs_df)
            print(f"加载作业数据: {len(data['jobs'])} 条")
        except Exception as e:
            print(f"加载作业数据失败: {e}")
            data['jobs'] = pd.DataFrame()
        
        # 加载工程数据
        try:
            projects_df = pd.read_csv(DATA_FILES['projects'])
            data['projects'] = self.cleaner.clean_projects_data(projects_df)
            print(f"加载工程数据: {len(data['projects'])} 条")
        except Exception as e:
            print(f"加载工程数据失败: {e}")
            data['projects'] = pd.DataFrame()
        
        # 加载文件数据
        try:
            files_df = pd.read_csv(DATA_FILES['files'])
            data['files'] = self.cleaner.clean_files_data(files_df)
            print(f"加载文件数据: {len(data['files'])} 条")
        except Exception as e:
            print(f"加载文件数据失败: {e}")
            data['files'] = pd.DataFrame()
        
        # 加载作业依赖关系数据
        try:
            job_dependencies_df = pd.read_csv(DATA_FILES['job_dependencies'])
            data['job_dependencies'] = self.cleaner.clean_job_dependencies_data(job_dependencies_df)
            print(f"加载作业依赖关系数据: {len(data['job_dependencies'])} 条")
        except Exception as e:
            print(f"加载作业依赖关系数据失败: {e}")
            data['job_dependencies'] = pd.DataFrame()
        
        return data
    
    def import_projects(self, data):
        """
        导入工程节点
        :param data: 数据字典
        """
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过工程节点导入")
            return
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                print(f"使用空间 {self.connection.space} 失败")
                return
            
            projects_df = data.get('projects', pd.DataFrame())
            for _, row in projects_df.iterrows():
                project_name = row.get('project_name', '').strip()
                application_system = row.get('application_system', '').strip()
                
                if not project_name:
                    continue
                
                # 插入Project节点（使用模板）
                query = PROJECT_NODE_INSERT_TEMPLATE.format(
                    project_name=project_name,
                    application_system=application_system
                )
                
                result = session.execute(query)
                print(f"执行导入命令: {query[:100]}...")
                print(f"执行结果: {result.is_succeeded()}, 错误: {result.error_msg() if not result.is_succeeded() else ''}")
    
    def import_files(self, data):
        """
        导入文件节点
        :param data: 数据字典
        """
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过文件节点导入")
            return
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                print(f"使用空间 {self.connection.space} 失败")
                return
            
            files_df = data.get('files', pd.DataFrame())
            for _, row in files_df.iterrows():
                file_path = row.get('file_path', '').strip()
                file_type = row.get('file_type', 'DATA')
                
                if not file_path:
                    continue
                
                # 插入File节点（使用模板）
                query = FILE_NODE_INSERT_TEMPLATE.format(
                    file_path=file_path,
                    file_type=file_type
                )
                
                result = session.execute(query)
                print(f"执行导入命令: {query[:100]}...")
                print(f"执行结果: {result.is_succeeded()}, 错误: {result.error_msg() if not result.is_succeeded() else ''}")
    
    def import_jobs(self, data):
        """
        导入作业节点
        :param data: 数据字典
        """
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过作业节点导入")
            return
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                print(f"使用空间 {self.connection.space} 失败")
                return
            
            jobs_df = data.get('jobs', pd.DataFrame())
            for _, row in jobs_df.iterrows():
                job_name = str(row.get('job_name', '')).strip()
                project_name = str(row.get('project_name', '')).strip()
                script_name = str(row.get('script_name', '')).strip()
                status = row.get('status', 'UNKNOWN')
                
                # 获取T-3到T天的状态
                t_minus_3_status = row.get('t_minus_3_status', 'UNKNOWN')
                t_minus_2_status = row.get('t_minus_2_status', 'UNKNOWN')
                t_minus_1_status = row.get('t_minus_1_status', 'UNKNOWN')
                t_status = row.get('t_status', 'UNKNOWN')
                
                # 处理时间字段，确保是字符串类型
                auto_start_time = str(row.get('auto_start_time', 0))
                latest_start_time = str(row.get('latest_start_time', 0))
                latest_end_time = str(row.get('latest_end_time', 0))
                
                if not job_name:
                    continue
                
                # 插入Job节点（使用模板）
                query = JOB_NODE_INSERT_TEMPLATE.format(
                    job_name=job_name,
                    project_name=project_name,
                    script_name=script_name,
                    status=status,
                    t_minus_3_status=t_minus_3_status,
                    t_minus_2_status=t_minus_2_status,
                    t_minus_1_status=t_minus_1_status,
                    t_status=t_status,
                    auto_start_time=auto_start_time,
                    latest_start_time=latest_start_time,
                    latest_end_time=latest_end_time
                )
                
                result = session.execute(query)
                print(f"执行导入命令: {query[:100]}...")
                print(f"执行结果: {result.is_succeeded()}, 错误: {result.error_msg() if not result.is_succeeded() else ''}")
    
    def import_belongs_to(self, data):
        """
        导入作业属于工程关系
        :param data: 数据字典
        """
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过作业属于工程关系导入")
            return
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                print(f"使用空间 {self.connection.space} 失败")
                return
            
            jobs_df = data.get('jobs', pd.DataFrame())
            for _, row in jobs_df.iterrows():
                job_name = row.get('job_name', '').strip()
                project_name = row.get('project_name', '').strip()
                
                if not job_name or not project_name:
                    continue
                
                # 插入BELONGS_TO边（使用模板）
                query = EDGE_INSERT_TEMPLATES['BELONGS_TO'].format(
                    job_name=job_name,
                    project_name=project_name
                )
                
                result = session.execute(query)
                print(f"执行关系导入命令: {query[:100]}...")
                print(f"执行结果: {result.is_succeeded()}, 错误: {result.error_msg() if not result.is_succeeded() else ''}")
    
    def import_job_dependencies(self, data):
        """
        导入作业依赖关系
        :param data: 数据字典
        """
        if not self.connection.connection_pool:
            print("无法连接到 NebulaGraph，跳过作业依赖关系导入")
            return
        
        with self.connection.get_session() as session:
            if not self.connection.use_space(session):
                print(f"使用空间 {self.connection.space} 失败")
                return
            
            job_dependencies_df = data.get('job_dependencies', pd.DataFrame())
            for _, row in job_dependencies_df.iterrows():
                source_job = str(row.get('source_job', '')).strip()
                target_job = str(row.get('target_job', '')).strip()
                dependency_type = row.get('dependency_type', 'INTERNAL')
                upstream_file_name = str(row.get('upstream_file_name', '')).strip()
                received_file_name = str(row.get('received_file_name', '')).strip()
                
                if not source_job or not target_job:
                    continue
                
                # 插入DEPENDS_ON_JOB边（使用模板）
                query = EDGE_INSERT_TEMPLATES['DEPENDS_ON_JOB'].format(
                    source_job=source_job,
                    target_job=target_job,
                    dependency_type=dependency_type,
                    upstream_file_name=upstream_file_name,
                    received_file_name=received_file_name
                )
                
                result = session.execute(query)
                print(f"执行关系导入命令: {query[:100]}...")
                print(f"执行结果: {result.is_succeeded()}, 错误: {result.error_msg() if not result.is_succeeded() else ''}")
    
    def import_all(self):
        """
        导入所有数据
        """
        print("加载数据...")
        data = self.load_data()
        
        print("\n导入工程节点...")
        self.import_projects(data)
        
        print("\n导入文件节点...")
        self.import_files(data)
        
        print("\n导入作业节点...")
        self.import_jobs(data)
        
        print("\n导入作业属于工程关系...")
        self.import_belongs_to(data)
        
        print("\n导入作业依赖关系...")
        self.import_job_dependencies(data)
        
        print("\n导入完成！")
