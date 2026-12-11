#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
清空图库数据，用来从「演示数据」切换到「自己的数据」。

两种模式：

  1) 全清重建（推荐，最干净）
     python scripts/reset_data.py --yes
     - DROP SPACE + CREATE SPACE（VID=FIXED_STRING(255)）
     - 重建 schema：job / project / file / job_error + 四类边 + 索引
     - 图库清空，属性结构保留（含 job_name_cn / main_job_name 等扩展字段）

  2) 只删指定子系统的数据（保留其他子系统）
     python scripts/reset_data.py --yes --only-projects ENGINEER_A,ENGINEER_B,ENGINEER_C,ENGINEER_D
     - 删掉这些子系统下的 job / file 节点、project 节点
     - 连带删除这些作业的 job_error 记录
     - 其他子系统（比如自己导入的 ABSS）不受影响

注意：
  - 只操作图库；异常统计读的 sqlite 需要另外处理（见文档）
  - 执行前请确认 nebula.yaml 指向正确的图库
"""

import sys
import time

sys.path.insert(0, '.')

from src.services.nebula_connection import NebulaConnection
from src.services.schema_manager import SchemaManager
from src.models.error_model import TAG_CREATION_QUERY, INDEX_CREATION_QUERY, INDEX_NAME

BATCH = 200


def chunks(seq, size):
    for i in range(0, len(seq), size):
        yield seq[i:i + size]


def reset_all(conn):
    with conn.connection_pool.session_context(conn.username, conn.password) as session:
        print('[reset] DROP SPACE IF EXISTS %s' % conn.space)
        r = session.execute('DROP SPACE IF EXISTS %s' % conn.space)
        if not r.is_succeeded():
            print('[reset] 删除空间失败: %s' % r.error_msg())
            return False

        print('[reset] 等待 3 秒后重建空间 ...')
        time.sleep(3)
        ddl = ('CREATE SPACE %s(partition_num=10, replica_factor=1, vid_type=FIXED_STRING(255))'
               % conn.space)
        print('[reset] %s' % ddl)
        r = session.execute(ddl)
        if not r.is_succeeded():
            print('[reset] 创建空间失败: %s' % r.error_msg())
            return False

    print('[reset] 等待 schema 同步（10 秒）...')
    time.sleep(10)

    print('[reset] 重建 tag / edge / index ...')
    SchemaManager('config/config.yaml').create_schema()

    # 镜像里可能还是旧版模型，把后加的属性显式补上（已存在则报错可忽略）
    print('[reset] 补齐后加属性 ...')
    time.sleep(2)
    with conn.connection_pool.session_context(conn.username, conn.password) as s2:
        s2.execute('USE %s' % conn.space)
        for ddl in (
            'ALTER TAG job ADD (job_name_cn string)',
            'ALTER TAG job ADD (main_job_name string, is_first_node string, '
            'alert_contact string, report_date string)',
            'ALTER TAG file ADD (file_name_cn string)',
        ):
            r = s2.execute(ddl)
            print('   %-70s %s' % (ddl[:70], r.is_succeeded()))
    time.sleep(3)

    with conn.connection_pool.session_context(conn.username, conn.password) as session:
        session.execute('USE %s' % conn.space)
        for q in (TAG_CREATION_QUERY, INDEX_CREATION_QUERY):
            r = session.execute(q)
            print('   %-60s %s' % (q.strip().split('\n')[0][:60], r.is_succeeded()))
        time.sleep(3)
        session.execute('REBUILD TAG INDEX %s' % INDEX_NAME)

    print('[reset] 完成：图库已清空，schema 已重建')
    return True


def reset_projects(conn, projects):
    with conn.connection_pool.session_context(conn.username, conn.password) as session:
        if not conn.use_space(session):
            print('[reset] 使用空间失败')
            return False

        vlist = ', '.join('"%s"' % p for p in projects)

        # 1) 这些子系统下的作业
        job_ids = set()
        r = session.execute('GO FROM %s OVER BELONGS_TO REVERSELY YIELD id($$) AS j' % vlist)
        if r.is_succeeded():
            for i in range(r.row_size()):
                job_ids.add(r.row_values(i)[0].as_string())
        print('[reset] 命中作业 %d 个' % len(job_ids))

        # 2) 这些子系统下的文件（按 file.project_name 过滤）
        file_ids = set()
        r = session.execute('LOOKUP ON file YIELD id(vertex) AS f, file.project_name AS p')
        if r.is_succeeded():
            for i in range(r.row_size()):
                vals = r.row_values(i)
                f, p = vals[0].as_string(), vals[1].as_string()
                if p in projects:
                    file_ids.add(f)
        print('[reset] 命中文件 %d 个' % len(file_ids))

        # 3) 这些作业的异常记录（job_error 的 VID = 作业名#时间）
        err_ids = set()
        r = session.execute('LOOKUP ON job_error YIELD id(vertex) AS v, job_error.job_name AS j')
        if r.is_succeeded():
            for i in range(r.row_size()):
                vals = r.row_values(i)
                if vals[1].as_string() in job_ids:
                    err_ids.add(vals[0].as_string())
        print('[reset] 命中异常记录 %d 条' % len(err_ids))

        # 4) 删除（WITH EDGE 才会连带删除关联边）
        total = 0
        for group, label in ((job_ids, '作业'), (file_ids, '文件'), (err_ids, '异常记录')):
            for batch in chunks(sorted(group), BATCH):
                q = 'DELETE VERTEX %s WITH EDGE' % ', '.join('"%s"' % v for v in batch)
                r = session.execute(q)
                if not r.is_succeeded():
                    print('[reset] 删除%s失败: %s' % (label, r.error_msg()))
                    return False
                total += len(batch)
        print('[reset] 已删除顶点 %d 个' % total)

        # 5) 删除 project 节点本身
        r = session.execute('DELETE VERTEX %s WITH EDGE' % vlist)
        print('[reset] 删除工程节点: %s' % ('OK' if r.is_succeeded() else r.error_msg()))

    print('[reset] 完成：%s 的数据已删除，其他子系统保留' % ', '.join(projects))
    return True


def main():
    if '--yes' not in sys.argv:
        print(__doc__)
        print('未加 --yes，未执行任何操作')
        return 2

    projects = []
    if '--only-projects' in sys.argv:
        idx = sys.argv.index('--only-projects')
        try:
            projects = [p.strip() for p in sys.argv[idx + 1].split(',') if p.strip()]
        except IndexError:
            print('--only-projects 后面要跟逗号分隔的子系统名')
            return 2

    conn = NebulaConnection('config/config.yaml')
    if not conn.connection_pool:
        print('[reset] 无法连接图库')
        return 1

    ok = reset_projects(conn, projects) if projects else reset_all(conn)
    conn.close()
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
