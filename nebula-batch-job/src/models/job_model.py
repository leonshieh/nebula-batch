
# 批量作业节点模型

# 标签创建语句
TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS job(
    job_name string,
    project_name string,
    script_name string,
    script_id string,
    status string,
    t_minus_3_status string,
    t_minus_2_status string,
    t_minus_1_status string,
    t_status string,
    auto_start_time string,
    latest_start_time string,
    latest_end_time string
)'''

# 索引创建语句
INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS job_name_index ON job(job_name)'

PROJECT_NAME_INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS job_project_name_index ON job(project_name)'

# 节点插入语句模板
NODE_INSERT_TEMPLATE = '''INSERT VERTEX job(
    job_name, project_name, script_name, script_id, status,
    t_minus_3_status, t_minus_2_status, t_minus_1_status, t_status,
    auto_start_time, latest_start_time, latest_end_time
) VALUES "{job_name}":(
    "{job_name}", "{project_name}", "{script_name}", "{script_id}", "{status}",
    "{t_minus_3_status}", "{t_minus_2_status}", "{t_minus_1_status}", "{t_status}",
    "{auto_start_time}", "{latest_start_time}", "{latest_end_time}"
)'''

# 验证查询语句
VALIDATION_QUERIES = {
    'count_jobs': 'MATCH (j:job) RETURN count(*)',
    'get_jobs': 'MATCH (j:job) RETURN j.job_name, j.script_name, j.status, j.t_minus_3_status, j.t_minus_2_status, j.t_minus_1_status, j.t_status, j.project_name',
    'fetch_job': 'FETCH PROP ON job "{job_name}" YIELD job.job_name, job.project_name, job.script_name, job.status',
    'get_outgoing_edges': 'MATCH (s)-[r]-&gt;(t) WHERE id(s) == "{node_id}" RETURN type(r), id(t), r',
    'get_incoming_edges': 'MATCH (s)-[r]-&gt;(t) WHERE id(t) == "{node_id}" RETURN type(r), id(s), r'
}

