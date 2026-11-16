
# 工程节点模型

# 标签创建语句
TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS project(
    project_name string,
    application_system string,
    created_at timestamp
)'''

# 索引创建语句
INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS project_name_index ON project(project_name(255))'

# 节点插入语句模板
NODE_INSERT_TEMPLATE = '''INSERT VERTEX project(
    project_name, application_system
) VALUES "{project_name}":(
    "{project_name}", "{application_system}"
)'''

# 验证查询语句
VALIDATION_QUERIES = {
    'count_projects': 'MATCH (p:project) RETURN count(*)',
    'get_projects': 'MATCH (p:project) RETURN p.project_name, p.application_system',
    'fetch_project': 'FETCH PROP ON project "{project_name}" YIELD project.project_name, project.application_system'
}

