#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
job_error -> sqlite 数据测试脚本。

验证内容：
  1. 表结构：job_error 表、job_error_name_index / job_error_project_index 索引存在；
  2. 行数：sqlite 行数与 CSV 导入源行数一致；
  3. 逐行一致性：按 VID 逐个字段（job_name/project_name/error_time/error_type/solution）与 CSV 一致；
  4. VID 唯一性：COUNT(vid) == COUNT(DISTINCT vid)；
  5. 关键字段非空：vid/job_name/error_time 必须非空；project_name 非空（避免统计出现「未知子系统」）；
  6. 按作业名查询：命中且字段一致。

用法：
    python scripts/test_job_error_sqlite.py
    python scripts/test_job_error_sqlite.py --db data/job_error.sqlite --csv data/error_records/error_solutions.csv
"""

import argparse
import csv
import os
import re
import sqlite3
import sys

DEFAULT_DB = os.path.join('data', 'job_error.sqlite')
DEFAULT_CSV = os.path.join('data', 'error_records', 'error_solutions.csv')


def norm(v):
    """统一比较用字符串：None/空 -> ''，其余 strip。"""
    if v is None:
        return ''
    s = str(v).strip()
    return s if s else ''


def infer_project(job_name):
    """与导入脚本一致的作业名兜底推断（job_<X>_... -> ENGINEER_<X>）。"""
    m = re.match(r'^job_([A-Za-z]+)_', job_name or '')
    return ('ENGINEER_' + m.group(1).upper()) if m else ''


def check(label, cond, detail=''):
    status = 'PASS' if cond else 'FAIL'
    print('[%s] %s%s' % (status, label, (' — ' + detail) if detail else ''))
    return bool(cond)


def main():
    parser = argparse.ArgumentParser(description='job_error sqlite 数据测试')
    parser.add_argument('--db', default=DEFAULT_DB, help='sqlite 数据库路径')
    parser.add_argument('--csv', default=DEFAULT_CSV, help='CSV 导入源路径')
    args = parser.parse_args()

    db_path = os.path.abspath(args.db)
    csv_path = os.path.abspath(args.csv)
    all_pass = True

    print('=' * 60)
    print(' job_error -> sqlite 测试')
    print(' sqlite: %s' % db_path)
    print(' csv   : %s' % csv_path)
    print('=' * 60)

    all_pass &= check('前置: sqlite 文件存在', os.path.isfile(db_path), db_path)
    all_pass &= check('前置: CSV 存在', os.path.isfile(csv_path), csv_path)

    conn = sqlite3.connect(db_path)
    try:
        # ---- 1. 表结构 ----
        tables = [r[0] for r in conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")]
        indexes = [r[0] for r in conn.execute(
            "SELECT name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%'")]
        all_pass &= check('表结构: job_error 表存在', 'job_error' in tables, str(tables))
        all_pass &= check('表结构: job_error_name_index 索引存在', 'job_error_name_index' in indexes, str(indexes))
        all_pass &= check('表结构: job_error_project_index 索引存在', 'job_error_project_index' in indexes, str(indexes))

        cols = [r[1] for r in conn.execute('PRAGMA table_info(job_error)')]
        all_pass &= check('表结构: 含 project_name 列', 'project_name' in cols, str(cols))

        # ---- 2/3/5/6. 数据 ----
        rows_sqlite = conn.execute(
            'SELECT vid, job_name, project_name, error_time, error_type, solution FROM job_error').fetchall()

        with open(csv_path, 'r', encoding='utf-8-sig', newline='') as f:
            reader = csv.DictReader(f)
            csv_rows = list(reader)
            fieldnames = reader.fieldnames or []
            if not csv_rows:
                all_pass &= check('数据: CSV 非空', False, 'CSV 无数据行')
                return finish(all_pass)

        has_project = '子系统' in fieldnames
        n_sqlite = len(rows_sqlite)
        n_csv = len(csv_rows)
        all_pass &= check('数据: sqlite 行数与 CSV 一致', n_sqlite == n_csv,
                          'sqlite=%d, csv=%d' % (n_sqlite, n_csv))

        by_vid = {}
        for r in rows_sqlite:
            by_vid[r[0]] = {
                'job_name': norm(r[1]), 'project_name': norm(r[2]),
                'error_time': norm(r[3]), 'error_type': norm(r[4]), 'solution': norm(r[5]),
            }

        expected_by_vid = {}
        for r in csv_rows:
            job = norm(r.get('作业名称', ''))
            vid = '%s#%s' % (job, norm(r.get('报错时间', '')))
            project = norm(r.get('子系统', '')) if has_project else ''
            if not project:
                project = infer_project(job)
            expected_by_vid[vid] = {
                'job_name': job,
                'project_name': project,
                'error_time': norm(r.get('报错时间', '')),
                'error_type': norm(r.get('报错类型', '')),
                'solution': norm(r.get('处理方式', '')),
            }

        all_pass &= check('数据: 全部 VID 与 CSV 一一对应', set(by_vid.keys()) == set(expected_by_vid.keys()),
                          'sqlite vid=%d, csv vid=%d' % (len(by_vid), len(expected_by_vid)))

        fields = ['job_name', 'project_name', 'error_time', 'error_type', 'solution']
        mismatches = []
        for vid, exp in expected_by_vid.items():
            if vid not in by_vid:
                mismatches.append('缺少 VID: %s' % vid)
                continue
            for field in fields:
                got, want = by_vid[vid][field], exp[field]
                if got != want:
                    mismatches.append('%s:%s got=%r want=%r' % (vid, field, got, want))
        all_pass &= check('逐行字段一致性（含子系统）', not mismatches, '; '.join(mismatches[:5]))

        # 4. VID 唯一性
        count_all = conn.execute('SELECT COUNT(*) FROM job_error').fetchone()[0]
        count_distinct = conn.execute('SELECT COUNT(DISTINCT vid) FROM job_error').fetchone()[0]
        all_pass &= check('唯一性: COUNT(vid)==COUNT(DISTINCT vid)', count_all == count_distinct,
                          'all=%d distinct=%d' % (count_all, count_distinct))

        # 5. 关键字段非空
        empty_count = conn.execute(
            "SELECT COUNT(*) FROM job_error WHERE vid IS NULL OR job_name IS NULL OR error_time IS NULL").fetchone()[0]
        all_pass &= check('字段非空: vid/job_name/error_time 无空值', empty_count == 0, '空值行数=%d' % empty_count)

        empty_project = conn.execute(
            "SELECT COUNT(*) FROM job_error WHERE project_name IS NULL OR TRIM(project_name) = ''").fetchone()[0]
        all_pass &= check('字段非空: project_name 无空值（统计不再落「未知子系统」）',
                          empty_project == 0, '空 subsystem 行数=%d' % empty_project)

        # 6. 按作业名查询
        target_vid = list(expected_by_vid.keys())[0]
        target_job = target_vid.split('#')[0]
        row = conn.execute(
            'SELECT vid, job_name, project_name, error_time, error_type, solution FROM job_error '
            'WHERE job_name = ? LIMIT 1', (target_job,)).fetchone()
        hit = row is not None
        ok_fields = True
        if row:
            want = expected_by_vid[target_vid]
            if norm(row[0]) != target_vid:
                ok_fields = False
            for i, field in enumerate(fields):
                if norm(row[i + 1]) != want[field]:
                    ok_fields = False
        all_pass &= check('按作业名查询: 命中目标记录', hit, '作业名=%s' % target_job)
        all_pass &= check('按作业名查询: 字段与 CSV 一致（含子系统）', ok_fields, 'target_vid=%s' % target_vid)

        print()
    finally:
        conn.close()

    return finish(all_pass)


def finish(all_pass):
    print()
    print('=' * 60)
    print(' 测试结果: %s' % ('全部通过' if all_pass else '存在失败项'))
    print('=' * 60)
    return 0 if all_pass else 1


if __name__ == '__main__':
    sys.exit(main())
