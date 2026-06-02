
# 文件节点模型

# 标签创建语句
TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS file(
    file_path string,
    file_type string,
    file_category string,
    description string,
    size int,
    last_modified timestamp
)'''

INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS file_path_index ON file(file_path)'

NODE_INSERT_TEMPLATE = '''INSERT VERTEX file(
    file_path, file_type, file_category, description
) VALUES "{file_path}":(
    "{file_path}", "{file_type}", "{file_category}", "{description}"
)'''

VALIDATION_QUERIES = {
    'count_files': 'MATCH (f:file) RETURN count(*)',
    'get_files': 'MATCH (f:file) RETURN f.file_path, f.file_type, f.file_category, f.description',
    'fetch_file': 'FETCH PROP ON file "{file_path}" YIELD file.file_path, file.file_type, file.file_category, file.description'
}

