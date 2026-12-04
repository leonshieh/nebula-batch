
# 批量作业节点模型

# 标签创建语句
# job_name_cn：作业中文名称（可选，导入时可按「中文名称」列填写）
TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS job(
    job_name string,
    job_name_cn string,
    main_job_name string,
    is_first_node string,
    alert_contact string,
    report_date string,
    project_name string,
    script_name string,
    script_id string
)'''

# 索引创建语句
INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS job_name_index ON job(job_name(255))'

PROJECT_NAME_INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS job_project_name_index ON job(project_name(255))'

# 节点插入语句模板
NODE_INSERT_TEMPLATE = '''INSERT VERTEX job(
    job_name, job_name_cn, project_name, script_name, script_id,
    main_job_name, is_first_node, alert_contact, report_date
) VALUES "{job_name}":(
    "{job_name}", "{job_name_cn}", "{project_name}", "{script_name}", "{script_id}",
    "{main_job_name}", "{is_first_node}", "{alert_contact}", "{report_date}"
)'''

# 验证查询语句
VALIDATION_QUERIES = {
    'count_jobs': 'MATCH (j:job) RETURN count(*)',
    'get_jobs': 'MATCH (j:job) RETURN j.job_name, j.script_name, j.project_name',
    'fetch_job': 'FETCH PROP ON job "{job_name}" YIELD job.job_name, job.project_name, job.script_name',
    'get_outgoing_edges': 'MATCH (s)-[r]-&gt;(t) WHERE id(s) == "{node_id}" RETURN type(r), id(t), r',
    'get_incoming_edges': 'MATCH (s)-[r]-&gt;(t) WHERE id(t) == "{node_id}" RETURN type(r), id(s), r'
}
