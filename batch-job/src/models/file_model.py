
# 文件节点模型

# 标签创建语句
# file_name_cn：文件中文名称（可选）
TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS file(
    file_name string,
    file_name_cn string,
    file_type string,
    file_category string,
    description string,
    project_name string
)'''

INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS file_name_index ON file(file_name(255))'

NODE_INSERT_TEMPLATE = '''INSERT VERTEX file(
    file_name, file_name_cn, file_type, file_category, description, project_name
) VALUES "{file_name}":(
    "{file_name}", "{file_name_cn}", "{file_type}", "{file_category}", "{description}", "{project_name}"
)'''

VALIDATION_QUERIES = {
    'count_files': 'MATCH (f:file) RETURN count(*)',
    'get_files': 'MATCH (f:file) RETURN f.file_name, f.file_type, f.file_category, f.description, f.project_name',
    'fetch_file': 'FETCH PROP ON file "{file_name}" YIELD file.file_name, file.file_type, file.file_category, file.description, file.project_name'
}
