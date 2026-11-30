#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
搭建 job_error 表对应的本地 sqlite 数据库。

目的：把 NebulaGraph 标签 job_error 的数据迁移到本地 sqlite，供「链路异常统计」界面直接读取，
      避免每次从 Nebula 实时拉取，也可以配合手工维护脚本做离线全量导入。

表结构（与 Nebula 标签 job_error 保持一致 + 增加 VID 主键以便幂等覆盖）:

    job_error (
        vid           TEXT PRIMARY KEY,   -- VID = job_name#error_time（同 Nebula 的 vid 规则）
        job_name      TEXT NOT NULL,      -- 作业名称
        project_name  TEXT,               -- 所属子系统（从 job 标签回填 / CSV 提供）
        error_time    TEXT NOT NULL,      -- 报错时间
        error_type    TEXT,               -- 报错类型
        solution      TEXT,               -- 处理方式
        imported_at   TEXT NOT NULL       -- 导入到 sqlite 的时间（操作溯源）
    )

索引：job_error_name_index（job_name(255)），与 Nebula 的索引同名，便于按作业名回查。

用法：
    python scripts/init_job_error_sqlite.py                 # 建库建表（幂等，已存在则跳过）
    python scripts/init_job_error_sqlite.py --db /path/db.sqlite
"""

import argparse
import os
import sqlite3
import sys

DEFAULT_DB = os.path.join('data', 'job_error.sqlite')

# 建表 + 索引（幂等：IF NOT EXISTS）
CREATE_SQL = """
CREATE TABLE IF NOT EXISTS job_error (
    vid          TEXT PRIMARY KEY,
    job_name     TEXT NOT NULL,
    project_name TEXT,
    error_time   TEXT NOT NULL,
    error_type   TEXT,
    solution     TEXT,
    imported_at  TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS job_error_name_index ON job_error(job_name);
CREATE INDEX IF NOT EXISTS job_error_project_index ON job_error(project_name);
"""


def init_job_error_sqlite(db_path=DEFAULT_DB):
    """创建（或复用）sqlite 数据库及 job_error 表，返回 db_path。"""
    db_path = os.path.abspath(db_path)
    os.makedirs(os.path.dirname(db_path), exist_ok=True)

    # 若已存在同名数据库，先建好表结构；全量导入脚本会随后 DROP+重建以实现覆盖。
    conn = sqlite3.connect(db_path)
    try:
        # 兼容旧库：已存在 job_error 表但缺少 project_name 列时，自动补列（迁移）
        existing = conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='job_error'"
        ).fetchone()
        if existing:
            cols = [r[1] for r in conn.execute('PRAGMA table_info(job_error)')]
            if 'project_name' not in cols:
                conn.execute('ALTER TABLE job_error ADD COLUMN project_name TEXT')
                conn.commit()
                print('[migrate] 旧表已补充 project_name 列')

        conn.executescript(CREATE_SQL)  # 建表 + 索引（幂等，可多语句）
        # 校验表结构存在
        table = conn.execute(
            'SELECT sql FROM sqlite_master WHERE type="table" AND name="job_error"'
        ).fetchone()
        if not table:
            raise RuntimeError('job_error 表创建失败')
        print('[ok] sqlite 数据库已就绪: %s' % db_path)
        print('[ok] job_error 表结构:')
        print(table[0])
        conn.commit()
    finally:
        conn.close()
    return db_path


def main():
    parser = argparse.ArgumentParser(description='搭建 job_error 本地 sqlite 数据库')
    parser.add_argument('--db', default=DEFAULT_DB,
                        help='sqlite 数据库路径（默认: data/job_error.sqlite）')
    args = parser.parse_args()

    db_path = init_job_error_sqlite(args.db)
    print('[done] 初始化完成，数据库: %s' % db_path)
    return 0


if __name__ == '__main__':
    sys.exit(main())
