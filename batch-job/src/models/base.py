# 基础模型 - 共享常量

# 状态映射
STATUS_MAP = {
    '未运行': 'NOT_RUNNING',
    '运行中': 'RUNNING',
    '已完成': 'COMPLETED',
    '异常': 'FAILED',
    '未知': 'UNKNOWN',
    '等待': 'WAITING',
    '执行': 'EXECUTING',
    '结束': 'FINISHED',
    '报错': 'ERROR'
}

# 依赖类型映射
DEPENDENCY_TYPE_MAP = {
    '本工程': 'INTERNAL',
    '外部工程': 'EXTERNAL'
}

# 文件类型映射
FILE_TYPE_MAP = {
    '数据文件': 'DATA',
    '标识文件': 'FLAG'
}

# 数据文件路径配置
DATA_FILES = {
    'jobs': 'data/jobs.csv',
    'projects': 'data/projects.csv',
    'files': 'data/files.csv',
    'job_dependencies': 'data/job_dependencies.csv'
}

# 通用验证查询语句
COMMON_VALIDATION_QUERIES = {
    'list_spaces': 'SHOW SPACES',
    'use_space': 'USE {space}',
    'list_tags': 'SHOW TAGS',
    'list_edges': 'SHOW EDGES'
}
