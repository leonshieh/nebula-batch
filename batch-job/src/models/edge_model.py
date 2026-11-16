
# 边模型

# 边类型创建语句
EDGE_CREATION_QUERIES = {
    'BELONGS_TO': 'CREATE EDGE IF NOT EXISTS BELONGS_TO(created_at timestamp)',
    'DEPENDS_ON_JOB': 'CREATE EDGE IF NOT EXISTS DEPENDS_ON_JOB(dependency_type string, upstream_file_name string, received_file_name string)',
    'INPUT_FILE': 'CREATE EDGE IF NOT EXISTS INPUT_FILE(created_at timestamp)',
    'OUTPUT_FILE': 'CREATE EDGE IF NOT EXISTS OUTPUT_FILE(created_at timestamp)'
}

# 边索引创建语句
# 说明：导入跨系统依赖时需要 MATCH (f:file)-[:INPUT_FILE]->(j:job)-[:BELONGS_TO]->(p:project)，
# NebulaGraph 的 MATCH 要求模式里用到的点/边都有索引，因此补一个 BELONGS_TO 的边索引。
EDGE_INDEX_CREATION_QUERIES = {
    'input_file_index': 'CREATE EDGE INDEX IF NOT EXISTS input_file_index ON INPUT_FILE()',
    'output_file_index': 'CREATE EDGE INDEX IF NOT EXISTS output_file_index ON OUTPUT_FILE()',
    'depends_on_job_index': 'CREATE EDGE INDEX IF NOT EXISTS depends_on_job_index ON DEPENDS_ON_JOB(dependency_type(50))',
    'belongs_to_index': 'CREATE EDGE INDEX IF NOT EXISTS belongs_to_index ON BELONGS_TO()'
}

# 边插入语句模板
EDGE_INSERT_TEMPLATES = {
    'BELONGS_TO': 'INSERT EDGE BELONGS_TO() VALUES "{job_name}"->"{project_name}":()',
    'DEPENDS_ON_JOB': 'INSERT EDGE DEPENDS_ON_JOB(dependency_type, upstream_file_name, received_file_name) VALUES "{source_job}"->"{target_job}":("{dependency_type}", "{upstream_file_name}", "{received_file_name}")',
    'INPUT_FILE': 'INSERT EDGE INPUT_FILE() VALUES "{file_name}"->"{job_name}":()',
    'OUTPUT_FILE': 'INSERT EDGE OUTPUT_FILE() VALUES "{job_name}"->"{file_name}":()'
}

# 验证查询语句
VALIDATION_QUERIES = {
    'count_belongs_to': 'MATCH (j:job)-[r:BELONGS_TO]->(p:project) RETURN count(*)',
    'get_belongs_to': 'MATCH (j:job)-[r:BELONGS_TO]->(p:project) RETURN j.job_name, p.project_name',
    'count_depends_on_job': 'MATCH (j1:job)-[r:DEPENDS_ON_JOB]->(j2:job) RETURN count(*)',
    'get_depends_on_job': 'MATCH (j1:job)-[r:DEPENDS_ON_JOB]->(j2:job) RETURN j1.job_name, j2.job_name, r.dependency_type, r.upstream_file_name, r.received_file_name',
    'count_input_files': 'MATCH (f:file)<-[r:INPUT_FILE]-(j:job) RETURN count(*)',
    'count_output_files': 'MATCH (j:job)-[r:OUTPUT_FILE]->(f:file) RETURN count(*)',
    'count_all_files': 'MATCH (f:file) RETURN count(*)'
}
