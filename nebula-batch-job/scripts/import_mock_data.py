"""
导入mock数据到 NebulaGraph
使用标准csv库避免pandas性能问题
"""

import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

import csv
from src.services.nebula_connection import NebulaConnection
from src.models.job_model import NODE_INSERT_TEMPLATE as JOB_NODE_INSERT_TEMPLATE
from src.models.project_model import NODE_INSERT_TEMPLATE as PROJECT_NODE_INSERT_TEMPLATE
from src.models.file_model import NODE_INSERT_TEMPLATE as FILE_NODE_INSERT_TEMPLATE
from src.models.edge_model import EDGE_INSERT_TEMPLATES


class MockDataImporter:
    def __init__(self, config_path):
        self.connection = NebulaConnection(config_path)
        self.data_dir = 'data'
    
    def _find_csv_files(self, subdir):
        dir_path = os.path.join(self.data_dir, subdir)
        if not os.path.exists(dir_path):
            return []
        
        csv_files = []
        for filename in os.listdir(dir_path):
            if filename.endswith('.csv'):
                csv_files.append(os.path.join(dir_path, filename))
        return csv_files
    
    def _execute_import(self, data_list, query_builder, success_msg, error_msg_prefix):
        if not data_list:
            return 0, 0
        
        inserted_count = 0
        session_context = self.connection.get_session()
        if not session_context:
            return 0, len(data_list)
        
        try:
            with session_context as session:
                if not self.connection.use_space(session):
                    print(f"使用空间 {self.connection.space} 失败")
                    return 0, len(data_list)
                
                for item in data_list:
                    try:
                        query = query_builder(item)
                        result = session.execute(query)
                        if result.is_succeeded():
                            inserted_count += 1
                    except Exception as e:
                        print(f"  {error_msg_prefix}: {item}, 错误: {e}")
        except Exception as e:
            print(f"会话错误: {e}")
        
        print(success_msg.format(inserted_count, len(data_list)))
        return inserted_count, len(data_list)
    
    def import_projects(self):
        csv_files = self._find_csv_files('projects')
        if not csv_files:
            print("projects 子目录中没有 CSV 文件")
            return []
        
        all_projects = []
        for file_path in csv_files:
            print(f"\n处理文件: {file_path}")
            with open(file_path, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    all_projects.append({
                        'project_name': row['project_name'],
                        'application_system': row['application_system']
                    })
        
        if not all_projects:
            print("没有工程数据")
            return []
        
        def build_query(item):
            return PROJECT_NODE_INSERT_TEMPLATE.format(**item)
        
        self._execute_import(
            all_projects, build_query,
            "成功导入 {}/{} 个工程",
            "导入工程失败"
        )
        return all_projects
    
    def import_jobs(self):
        csv_files = self._find_csv_files('internal_jobs')
        if not csv_files:
            print("internal_jobs 子目录中没有 CSV 文件")
            return []
        
        all_jobs = []
        for file_path in csv_files:
            print(f"\n处理文件: {file_path}")
            with open(file_path, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    job_name = row['作业名称']
                    project_name = row['子系统名称']
                    script_name = row.get('脚本名称', job_name)
                    script_id = row['操作步骤序号']
                    
                    all_jobs.append({
                        'job_name': job_name,
                        'project_name': project_name,
                        'script_name': script_name,
                        'script_id': script_id,
                        'upstream_job': row.get('依赖作业', '')
                    })
        
        if not all_jobs:
            print("没有作业数据")
            return []
        
        def build_query(item):
            return JOB_NODE_INSERT_TEMPLATE.format(**item)
        
        self._execute_import(
            all_jobs, build_query,
            "成功导入 {}/{} 个作业",
            "导入作业失败"
        )
        return all_jobs
    
    def import_belongs_to(self, all_jobs):
        if not all_jobs:
            return
        
        data = [{'job_name': j['job_name'], 'project_name': j['project_name']} for j in all_jobs]
        
        def build_query(item):
            return EDGE_INSERT_TEMPLATES['BELONGS_TO'].format(**item)
        
        self._execute_import(
            data, build_query,
            "成功导入 {}/{} 个BELONGS_TO关系",
            "导入BELONGS_TO关系失败"
        )
    
    def import_internal_dependencies(self, all_jobs):
        if not all_jobs:
            return
        
        dependencies = []
        for job in all_jobs:
            if job['upstream_job']:
                upstream_jobs = [j.strip() for j in job['upstream_job'].split(' ') if j.strip()]
                for upstream in upstream_jobs:
                    dependencies.append({
                        'source_job': upstream,
                        'target_job': job['job_name'],
                        'dependency_type': "INTERNAL",
                        'upstream_file_name': "",
                        'received_file_name': ""
                    })
        
        if not dependencies:
            print("没有工程内部依赖关系")
            return
        
        def build_query(item):
            return EDGE_INSERT_TEMPLATES['DEPENDS_ON_JOB'].format(**item)
        
        self._execute_import(
            dependencies, build_query,
            "成功导入 {}/{} 个内部依赖关系",
            "导入内部依赖关系失败"
        )
    
    def import_cross_dependencies(self):
        """从cross_jobs和files.csv推导跨系统作业依赖关系
        
        cross_jobs仅包含文件信息（源文件、目标文件），不含作业名称。
        通过files.csv中的文件-作业关联关系推导出上下游作业。
        """
        csv_files = self._find_csv_files('cross_jobs')
        if not csv_files:
            print("cross_jobs 子目录中没有 CSV 文件")
            return
        
        # 先从files.csv构建文件名到作业的映射
        file_csv_files = self._find_csv_files('files')
        file_to_jobs = {}  # file_name -> list of {job_name, direction, project_name}
        for file_path in file_csv_files:
            with open(file_path, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    fn = row['file_name']
                    if fn not in file_to_jobs:
                        file_to_jobs[fn] = []
                    file_to_jobs[fn].append({
                        'job_name': row['job_name'],
                        'direction': row['direction'],
                        'project_name': row['project_name']
                    })
        
        all_dependencies = []
        for file_path in csv_files:
            print(f"\n处理文件: {file_path}")
            with open(file_path, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    source_file = row.get('源文件名称', '')
                    received_file = row.get('目标文件名称', '')
                    
                    # 从files.csv查找源文件对应的output作业
                    source_jobs = file_to_jobs.get(source_file, [])
                    upstream_job = None
                    for fj in source_jobs:
                        if fj['direction'] == 'output':
                            upstream_job = fj['job_name']
                            break
                    
                    # 从files.csv查找目标文件对应的input作业
                    received_jobs = file_to_jobs.get(received_file, [])
                    downstream_job = None
                    for fj in received_jobs:
                        if fj['direction'] == 'input':
                            downstream_job = fj['job_name']
                            break
                    
                    if upstream_job and downstream_job:
                        all_dependencies.append({
                            'source_job': upstream_job,
                            'target_job': downstream_job,
                            'dependency_type': "EXTERNAL",
                            'upstream_file_name': source_file,
                            'received_file_name': received_file
                        })
                    else:
                        print(f"  跳过: 源文件={source_file}(作业={upstream_job}), 目标文件={received_file}(作业={downstream_job})")
        
        if not all_dependencies:
            print("没有工程间依赖关系")
            return
        
        def build_query(item):
            return EDGE_INSERT_TEMPLATES['DEPENDS_ON_JOB'].format(**item)
        
        self._execute_import(
            all_dependencies, build_query,
            "成功导入 {}/{} 个跨工程依赖关系",
            "导入跨工程依赖关系失败"
        )
    
    def import_files_and_edges(self):
        csv_files = self._find_csv_files('files')
        if not csv_files:
            print("files 子目录中没有 CSV 文件")
            return
        
        unique_files = set()
        file_list = []
        edge_list = []
        
        for file_path in csv_files:
            print(f"\n处理文件: {file_path}")
            with open(file_path, 'r', encoding='utf-8') as f:
                reader = csv.DictReader(f)
                for row in reader:
                    file_name = row['file_name']
                    project_name = row['project_name']
                    direction = row['direction']
                    job_name = row['job_name']
                    file_category = row.get('file_category', '')
                    description = row.get('description', '')
                    
                    file_type = file_name.split('.')[-1] if '.' in file_name else 'csv'
                    
                    if file_name not in unique_files:
                        unique_files.add(file_name)
                        file_list.append({
                            'file_name': file_name,
                            'file_type': file_type,
                            'file_category': file_category,
                            'description': description,
                            'project_name': project_name
                        })
                    
                    edge_list.append({
                        'direction': direction,
                        'file_name': file_name,
                        'job_name': job_name
                    })
        
        if not file_list and not edge_list:
            print("没有文件数据")
            return
        
        def build_file_query(item):
            return FILE_NODE_INSERT_TEMPLATE.format(**item)
        
        self._execute_import(
            file_list, build_file_query,
            "成功导入 {}/{} 个文件节点",
            "导入文件失败"
        )
        
        edge_queries = []
        for item in edge_list:
            try:
                if item['direction'] == 'input':
                    query = EDGE_INSERT_TEMPLATES['INPUT_FILE'].format(
                        file_name=item['file_name'],
                        job_name=item['job_name']
                    )
                elif item['direction'] == 'output':
                    query = EDGE_INSERT_TEMPLATES['OUTPUT_FILE'].format(
                        job_name=item['job_name'],
                        file_name=item['file_name']
                    )
                else:
                    continue
                edge_queries.append((query, item))
            except Exception as e:
                print(f"  构建文件边查询失败: {item}, 错误: {e}")
        
        inserted_edges = 0
        session_context = self.connection.get_session()
        if session_context:
            try:
                with session_context as session:
                    if self.connection.use_space(session):
                        for query, item in edge_queries:
                            try:
                                result = session.execute(query)
                                if result.is_succeeded():
                                    inserted_edges += 1
                            except Exception as e:
                                print(f"  导入文件边失败: {item}, 错误: {e}")
            except Exception as e:
                print(f"会话错误: {e}")
        
        print(f"成功导入 {inserted_edges}/{len(edge_queries)} 个文件边")
    
    def import_all(self):
        print("开始导入mock数据...")
        
        print("\n1. 导入工程节点...")
        self.import_projects()
        
        print("\n2. 导入作业节点...")
        all_jobs = self.import_jobs()
        
        if all_jobs:
            print("\n3. 导入作业属于工程关系...")
            self.import_belongs_to(all_jobs)
            
            print("\n4. 导入工程内部依赖关系...")
            self.import_internal_dependencies(all_jobs)
        
        print("\n5. 导入工程间依赖关系...")
        self.import_cross_dependencies()
        
        print("\n6. 导入文件节点和文件边...")
        self.import_files_and_edges()
        
        print("\nMock数据导入完成！")


if __name__ == '__main__':
    config_path = 'config/config.yaml'
    importer = MockDataImporter(config_path)
    importer.import_all()
