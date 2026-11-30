#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
job_error 表「手工维护脚本」—— 全量导入（NebulaGraph / CSV -> 本地 sqlite）。

用途
----
把 NebulaGraph 标签 job_error（或本地 CSV）中的异常处理记录，全量导入到本地 sqlite 数据库，
供「链路异常统计」界面直接读取；也可作为离线数据维护的入口（重新导入/重导历史数据）。

导入语义（全量覆盖，幂等）
--------------------------
两种数据源，均全量覆盖、幂等：

A. NebulaGraph -> sqlite（默认）：
  1. 幂等建立/补建 job_error 标签与索引；
  2. LOOKUP 拉取 job_error 全部记录；
  3. 按作业名从 job 标签回填所属子系统 project_name（避免统计出现「未知子系统」）；
  4. 删除本地已有 job_error 表，重建后写入（保证与 Nebula 一致，不累积脏数据）；
  5. 回读校验总数，打印抽样。

B. 本地 CSV -> sqlite（--csv 指定文件）：
  1. 读取 CSV（表头：作业名称、子系统、报错时间、报错类型、处理方式；「子系统」可省略）；
  2. 子系统缺失时按作业名前缀兜底（job_A_... -> ENGINEER_A）；
  3. 删除本地已有 job_error 表，重建后写入（全量覆盖、幂等）。

表结构
------
job_error (
    vid          TEXT PRIMARY KEY,  -- VID = job_name#error_time（同 Nebula）
    job_name     TEXT NOT NULL,
    project_name TEXT,              -- 所属子系统（关键：统计按子系统分组）
    error_time   TEXT NOT NULL,
    error_type   TEXT,
    solution     TEXT,
    imported_at  TEXT NOT NULL
)
索引：job_error_name_index(job_name)、job_error_project_index(project_name)。

用法
----
    # 全量导入（默认：从 Nebula，含子系统回填）
    python scripts/import_job_error_to_sqlite.py

    # 指定 sqlite 路径
    python scripts/import_job_error_to_sqlite.py --db data/job_error.sqlite

    # 只拉取前 N 条（试跑）
    python scripts/import_job_error_to_sqlite.py --limit 20

    # 从本地 CSV 全量导入（模拟/历史异常数据）
    python scripts/import_job_error_to_sqlite.py --csv data/error_records/error_solutions.csv

    # 连接 Nebula 不可用时，先单独执行初始化建表
    python scripts/init_job_error_sqlite.py --db data/job_error.sqlite
"""

import argparse
import csv
import os
import re
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

import init_job_error_sqlite as init_mod

# 与 error_model.py 保持一致（LOOKUP 字段必须带标签前缀，否则会被解析为标签名）
LOOKUP_ALL_QUERY = (
    'LOOKUP ON job_error YIELD '
    'id(vertex) AS vid, job_error.job_name AS j, job_error.error_time AS t, '
    'job_error.error_type AS ty, job_error.solution AS s'
)

CSV_HEADER = ['作业名称', '报错时间', '报错类型', '处理方式']
CSV_OPTIONAL_PROJECT = '子系统'


def ensure_job_error_tag(session):
    """幂等创建 job_error 标签与索引（标签不存在时补建），保证 LOOKUP 可执行。"""
    from src.models.error_model import TAG_CREATION_QUERY, INDEX_CREATION_QUERY

    for query in (TAG_CREATION_QUERY, INDEX_CREATION_QUERY):
        result = session.execute(query)
        print('  建标签/索引: %s -> %s' % (query.strip().split('\n')[0][:40], result.is_succeeded()))
    return True


def clean_value(value):
    """把 Nebula 返回值转成干净字符串；NULL 转为 None，空串保留。"""
    if value is None:
        return None
    s = str(value).strip()
    if s in ('__NULL__', ''):
        return None if s == '__NULL__' else ''
    return s


def infer_project(job_name):
    """作业名兜底推断子系统：job_<X>_... -> ENGINEER_<X>（仅用于模拟数据缺列时）。"""
    m = re.match(r'^job_([A-Za-z]+)_', job_name or '')
    if m:
        return 'ENGINEER_' + m.group(1).upper()
    return None


def backfill_project_names(session, rows):
    """按作业名从 job 标签批量回填 project_name，返回 jobName -> projectName。"""
    names = sorted({r['job_name'] for r in rows if r.get('job_name')})
    mapping = {}
    if not names:
        return mapping

    batch = 100
    for start in range(0, len(names), batch):
        chunk = names[start:start + batch]
        name_list = ','.join('"%s"' % n.replace('"', '\\"') for n in chunk)
        query = ('LOOKUP ON job WHERE job.job_name IN [%s] YIELD '
                 'job.job_name AS j, job.project_name AS p') % name_list
        res = session.execute(query)
        if not res.is_succeeded():
            print('  [警告] 回填子系统失败（job 标签查询）: %s' % res.error_msg())
            continue
        for i in range(res.row_size()):
            vals = res.row_values(i)
            job = clean_value(vals[0]) if len(vals) > 0 else None
            project = clean_value(vals[1]) if len(vals) > 1 else None
            if job and project:
                mapping[job] = project

    filled = 0
    for r in rows:
        if not r.get('project_name'):
            p = mapping.get(r['job_name'])
            if p:
                r['project_name'] = p
                filled += 1
    print('  子系统回填完成: %d/%d 条（job 标签命中 %d 个）' % (filled, len(rows), len(mapping)))
    return mapping


def read_nebula_rows(connection, limit=None):
    """从 Nebula 读取 job_error 全部（或前 limit 条）记录，并回填 project_name。"""
    with connection.get_session() as session:
        if not connection.use_space(session):
            print('使用空间失败，无法读取 job_error')
            return None

        ensure_job_error_tag(session)

        print('读取 Nebula job_error ...')
        result = session.execute(LOOKUP_ALL_QUERY)
        if not result.is_succeeded():
            print('读取 job_error 失败: %s' % result.error_msg())
            return None

        count = result.row_size()
        if count == 0:
            print('Nebula 中 job_error 无数据（0 条），sqlite 将重建为空表。')
            return []

        total = 0
        rows = []
        for i in range(min(count, limit) if limit else count):
            values = result.row_values(i)
            if len(values) < 5:
                continue
            vid = clean_value(values[0])
            job_name = clean_value(values[1])
            error_time = clean_value(values[2])
            error_type = clean_value(values[3])
            solution = clean_value(values[4])
            if not vid or not job_name or not error_time:
                continue  # 缺关键字段视为脏数据，跳过
            rows.append({
                'vid': vid,
                'job_name': job_name,
                'project_name': None,
                'error_time': error_time,
                'error_type': error_type,
                'solution': solution,
            })
            total += 1
        print('  读取完成: 命中 %d 条（共 %d 行）' % (total, count))

        # 关键：按作业名从 job 标签回填子系统，避免统计出现「未知子系统」
        backfill_project_names(session, rows)
        return rows


def read_csv_rows(csv_path, limit=None):
    """从本地 CSV 读取 job_error 记录（「子系统」列可选）。"""
    if not os.path.isfile(csv_path):
        print('CSV 不存在: %s' % csv_path)
        return None

    with open(csv_path, 'r', encoding='utf-8-sig', newline='') as f:
        reader = csv.DictReader(f)
        fieldnames = reader.fieldnames or []
        if not fieldnames:
            print('CSV 为空或缺少表头: %s' % csv_path)
            return None
        missing = [c for c in CSV_HEADER if c not in fieldnames]
        if missing:
            print('CSV 缺少必要列: %s（需要 %s）' % (missing, CSV_HEADER))
            return None
        has_project = CSV_OPTIONAL_PROJECT in fieldnames

        rows = []
        for raw in reader:
            if not raw.get('作业名称'):
                continue  # 跳过空行
            job_name = (raw.get('作业名称') or '').strip()
            error_time = (raw.get('报错时间') or '').strip()
            if not job_name or not error_time:
                continue  # 缺关键字段视为脏数据，跳过
            project = ((raw.get(CSV_OPTIONAL_PROJECT) or '').strip()) if has_project else ''
            if not project:
                project = infer_project(job_name)
            vid = '%s#%s' % (job_name, error_time)
            rows.append({
                'vid': vid,
                'job_name': job_name,
                'project_name': project or None,
                'error_time': error_time,
                'error_type': (raw.get('报错类型') or '').strip() or None,
                'solution': (raw.get('处理方式') or '').strip() or None,
            })

    if limit is not None:
        rows = rows[:limit]
    return rows


def write_to_sqlite(db_path, rows):
    """全量覆盖写入 sqlite（先删表重建，保证幂等）。"""
    db_path = os.path.abspath(db_path)
    init_mod.init_job_error_sqlite(db_path)  # 确保表结构存在

    import sqlite3
    now = time.strftime('%Y-%m-%dT%H:%M:%S%z')

    conn = sqlite3.connect(db_path)
    try:
        # 全量覆盖：删除旧表后重建（含 project_name）
        conn.execute('DROP TABLE IF EXISTS job_error')
        conn.execute('''CREATE TABLE job_error (
            vid          TEXT PRIMARY KEY,
            job_name     TEXT NOT NULL,
            project_name TEXT,
            error_time   TEXT NOT NULL,
            error_type   TEXT,
            solution     TEXT,
            imported_at  TEXT NOT NULL
        )''')
        conn.execute('CREATE INDEX IF NOT EXISTS job_error_name_index ON job_error(job_name)')
        conn.execute('CREATE INDEX IF NOT EXISTS job_error_project_index ON job_error(project_name)')

        conn.executemany(
            'INSERT INTO job_error (vid, job_name, project_name, error_time, error_type, solution, imported_at) '
            'VALUES (?, ?, ?, ?, ?, ?, ?)',
            [(r['vid'], r['job_name'], r.get('project_name'), r['error_time'],
              r['error_type'], r['solution'], now) for r in rows],
        )
        conn.commit()

        # 回读校验
        total = conn.execute('SELECT COUNT(*) FROM job_error').fetchone()[0]
        print('  sqlite 写入完成: %d 条' % total)
        print('  校验行数: %d' % total)

        # 子系统分布（便于确认不再全是「未知」）
        dist = conn.execute(
            "SELECT COALESCE(NULLIF(project_name,''), '未知子系统') AS p, COUNT(*) "
            "FROM job_error GROUP BY p ORDER BY p"
        ).fetchall()
        print('  子系统分布: %s' % ', '.join('%s=%d' % (p, c) for p, c in dist))

        # 抽样打印
        sample = conn.execute(
            'SELECT vid, project_name, error_time, error_type, solution FROM job_error '
            'ORDER BY vid LIMIT 5'
        ).fetchall()
        print('  抽样（前 5 条）:')
        for row in sample:
            print('    %s | %s | %s | %s | %s' % tuple(row))
        return total
    finally:
        conn.close()


def import_from_nebula(db_path, limit=None):
    """数据源 A：NebulaGraph -> sqlite（含子系统回填，全量覆盖）。"""
    from src.services.nebula_connection import NebulaConnection

    conn = NebulaConnection()
    if not conn.connection_pool:
        print('无法连接 NebulaGraph，跳过导入（请先确认 nebula.yaml 与外部图库状态）')
        return 1

    rows = read_nebula_rows(conn, limit=limit)
    if rows is None:
        return 1
    if not rows:
        write_to_sqlite(db_path, [])
        return 0

    total = write_to_sqlite(db_path, rows)
    print('[done] job_error 全量导入完成: sqlite=%s，共 %d 条（来源: Nebula）' % (db_path, total))
    return 0


def import_from_csv(db_path, limit=None, csv_path=None):
    """数据源 B：本地 CSV -> sqlite（全量覆盖，手工维护模拟/历史异常数据）。"""
    if csv_path is None:
        csv_path = os.path.join('data', 'error_records', 'error_solutions.csv')
    rows = read_csv_rows(csv_path, limit=limit)
    if rows is None:
        return 1
    print('读取 CSV: %s，共 %d 条（应用 %d 条）' % (csv_path, len(rows), len(rows)))
    write_to_sqlite(db_path, rows)
    print('[done] job_error 全量导入完成: sqlite=%s，共 %d 条（来源: CSV）' % (db_path, len(rows)))
    return 0


def main():
    parser = argparse.ArgumentParser(description='job_error 全量导入（Nebula/CSV -> sqlite）')
    parser.add_argument('--db', default=os.path.join('data', 'job_error.sqlite'),
                        help='sqlite 数据库路径（默认: data/job_error.sqlite）')
    parser.add_argument('--limit', type=int, default=None,
                        help='只拉取前 N 条（试跑用，默认拉取全部）')
    parser.add_argument('--csv', default=None,
                        help='从指定 CSV 全量导入（表头：作业名称/子系统/报错时间/报错类型/处理方式，子系统可省略）')
    args = parser.parse_args()

    if args.csv:
        return import_from_csv(args.db, limit=args.limit, csv_path=args.csv)
    return import_from_nebula(args.db, limit=args.limit)


if __name__ == '__main__':
    sys.exit(main())
