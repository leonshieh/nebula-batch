
# 批量作业异常处理记录模型
#
# 一条记录 = 某个作业在某次异常中的处理方式。
# VID 用 "作业名#报错时间"，允许同一作业保留多条历史处理记录；
# job_name 单独建索引，供链路检索时按作业名批量回查。

TAG_CREATION_QUERY = '''CREATE TAG IF NOT EXISTS job_error(
    job_name string,
    error_time string,
    error_type string,
    solution string
)'''

INDEX_CREATION_QUERY = 'CREATE TAG INDEX IF NOT EXISTS job_error_name_index ON job_error(job_name(255))'

INDEX_NAME = 'job_error_name_index'

NODE_INSERT_TEMPLATE = '''INSERT VERTEX job_error(
    job_name, error_time, error_type, solution
) VALUES "{vid}":(
    "{job_name}", "{error_time}", "{error_type}", "{solution}"
)'''
