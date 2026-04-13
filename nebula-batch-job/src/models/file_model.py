
# 文件节点模型

# 标签创建语句
TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS file(
    file_path string,
    file_type string,
    size int,
    last_modified timestamp
)'''

# 索引创建语句
INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS file_path_index ON file(file_path)'

# 节点插入语句模板
NODE_INSERT_TEMPLATE = '''INSERT VERTEX file(
    file_path, file_type
) VALUES "{file_path}":(
    "{file_path}", "{file_type}"
)'''

# 验证查询语句
VALIDATION_QUERIES = {
    'count_files': 'MATCH (f:file) RETURN count(*)',
    'get_files': 'MATCH (f:file) RETURN f.file_path, f.file_type',
    'fetch_file': 'FETCH PROP ON file "{file_path}" YIELD file.file_path, file.file_type'
}

