"""
创建 / 更新「批量作业异常处理」数据表（NebulaGraph 标签 job_error），并导入样例数据。

表结构（相当于关系库的一张表）：
    作业名 job_name | 报错时间 error_time | 报错类型 error_type | 处理方式 solution

VID = "作业名#报错时间"，同一作业可以保留多条历史处理记录；
job_name 建有索引，供链路检索时按作业名批量回查。

可重复执行：同名 VID 会覆盖，不会产生重复。
"""

import csv
import os
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from src.services.nebula_connection import NebulaConnection
from src.models.error_model import (
    TAG_CREATION_QUERY,
    INDEX_CREATION_QUERY,
    INDEX_NAME,
    NODE_INSERT_TEMPLATE,
)

CSV_PATH = 'data/error_records/error_solutions.csv'


def main():
    connection = NebulaConnection('config/config.yaml')
    if not connection.connection_pool:
        print('无法连接 NebulaGraph')
        return 1

    with connection.get_session() as session:
        if not connection.use_space(session):
            print('使用空间失败')
            return 1

        print('1) 创建标签与索引...')
        for query in (TAG_CREATION_QUERY, INDEX_CREATION_QUERY):
            result = session.execute(query)
            print('   %-60s 状态: %s' % (query.strip().split('\n')[0][:60], result.is_succeeded()))

        time.sleep(3)
        result = session.execute('REBUILD TAG INDEX %s' % INDEX_NAME)
        print('2) 重建索引 %s 状态: %s' % (INDEX_NAME, result.is_succeeded()))
        time.sleep(5)

        print('3) 导入 %s ...' % CSV_PATH)
        with open(CSV_PATH, 'r', encoding='utf-8') as f:
            rows = list(csv.DictReader(f))

        ok = 0
        fail = 0
        for row in rows:
            job_name = row['作业名称'].strip()
            error_time = row['报错时间'].strip()
            vid = '%s#%s' % (job_name, error_time)
            query = NODE_INSERT_TEMPLATE.format(
                vid=vid,
                job_name=job_name,
                error_time=error_time,
                error_type=row['报错类型'].strip(),
                solution=row['处理方式'].strip(),
            )
            result = session.execute(query)
            if result.is_succeeded():
                ok += 1
            else:
                fail += 1
                print('   失败: %s -> %s' % (vid, result.error_msg()))

        print('   导入完成: 成功 %d / 共 %d' % (ok, len(rows)))

        print('4) 校验总数...')
        result = session.execute('LOOKUP ON job_error YIELD id(vertex) AS vid')
        print('   job_error 记录数: %d' % (result.row_size() if result.is_succeeded() else -1))

        print('5) 探测按作业名查询的写法（供后端选用）...')
        sample = 'job_A_cd_IFM_AA_264'
        probes = [
            ('MATCH + IN',
             'MATCH (e:job_error) WHERE e.job_name IN ["%s"] RETURN e.job_name AS j, e.error_time AS t, '
             'e.error_type AS ty, e.solution AS s LIMIT 20' % sample),
            ('MATCH + OR',
             'MATCH (e:job_error) WHERE e.job_name == "%s" RETURN e.job_name AS j, e.error_time AS t, '
             'e.error_type AS ty, e.solution AS s LIMIT 20' % sample),
            ('LOOKUP + IN',
             'LOOKUP ON job_error WHERE job_error.job_name IN ["%s"] YIELD '
             'job_error.job_name AS j, job_error.error_time AS t, job_error.error_type AS ty, '
             'job_error.solution AS s' % sample),
            ('LOOKUP + ==',
             'LOOKUP ON job_error WHERE job_error.job_name == "%s" YIELD '
             'job_error.job_name AS j, job_error.error_time AS t, job_error.error_type AS ty, '
             'job_error.solution AS s' % sample),
        ]

        for label, query in probes:
            result = session.execute(query)
            if result.is_succeeded():
                print('   [OK]   %-14s 行数=%d' % (label, result.row_size()))
                for i in range(min(result.row_size(), 2)):
                    print('           %s' % (result.row_values(i),))
            else:
                print('   [FAIL] %-14s %s' % (label, result.error_msg()))

    return 0


if __name__ == '__main__':
    sys.exit(main())
