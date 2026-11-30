#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
生成「批量作业异常处理」样例数据：data/error_records/error_solutions.csv

用途：
  - importer 的 apply_error_records.py 会把它导入 Nebula 标签 job_error；
  - compose 的 sqlite 服务会把它导入 data/job_error.sqlite，供「异常统计」界面读取。

作业名从 data/internal_jobs/*.csv 里取真实生成的 mock 作业，
保证「异常统计 → 链路溯源」跳转、按作业名回查都能命中。

用法：
    python scripts/generate_mock_errors.py            # 默认 48 条
    python scripts/generate_mock_errors.py --count 80
"""

import argparse
import csv
import glob
import os
import random
from datetime import datetime, timedelta

OUTPUT = os.path.join('data', 'error_records', 'error_solutions.csv')
HEADERS = ['作业名称', '报错时间', '报错类型', '处理方式']

# 报错类型 -> 若干真实处置方式
ERROR_LIBRARY = {
    '上游文件未到达': [
        '等待上游产出后重跑；超过 02:30 手工触发上游补数',
        '联系上游系统确认下发时间，产出后重跑本作业',
        '上游补跑完成后重跑本作业，并核对文件号',
    ],
    '脚本执行失败': [
        '检查日志末尾报错并修复脚本后重跑',
        '回滚脚本至上一版本，验证通过后重跑',
        '修复脚本中的目录权限问题后重跑',
    ],
    '内存溢出': [
        '将 JVM 堆调至 4G 或按地区拆分批次后重跑',
        '降低单批处理条数至 5 万条后重跑',
        '清理临时表后重跑，并调整 GC 参数',
    ],
    '参数文件格式错误': [
        '校验 conf 模板版本；回滚到上一版本参数文件后重跑',
        '修正参数文件分隔符与编码后重跑',
        '重新下发参数文件并校验字段数后重跑',
    ],
    '依赖作业失败': [
        '上游作业重跑成功后再发起本作业',
        '跳过失败上游的增量部分，次日合并补跑',
    ],
    '资源不足': [
        '扩容存储配额并重新调度作业',
        '申请磁盘配额扩容后重新调度',
    ],
    '数据格式异常': [
        '增加数据校验前置检查并修正输入',
        '与上游确认数据口径，修正后再重跑',
    ],
    '超时': [
        '降低作业并发数并调大超时阈值',
        '优化作业执行并发策略，分批重跑',
    ],
}


def load_job_names():
    names = []
    for path in sorted(glob.glob(os.path.join('data', 'internal_jobs', '*.csv'))):
        with open(path, 'r', encoding='utf-8') as f:
            for row in csv.DictReader(f):
                name = (row.get('作业名称') or '').strip()
                if name:
                    names.append(name)
    return names


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--count', type=int, default=48)
    parser.add_argument('--seed', type=int, default=20261130)
    args = parser.parse_args()

    jobs = load_job_names()
    if not jobs:
        print('未找到 data/internal_jobs/*.csv，请先执行 scripts/generate_mock_data.py')
        return 1

    rng = random.Random(args.seed)
    now = datetime.now()
    picks = rng.sample(jobs, min(args.count, len(jobs)))

    rows = []
    for i in range(args.count):
        job = picks[i % len(picks)]
        error_type = rng.choice(list(ERROR_LIBRARY.keys()))
        solution = rng.choice(ERROR_LIBRARY[error_type])
        # 近 6 周内，工作日的凌晨/早上批次更真实
        days_ago = rng.randint(0, 41)
        stamp = now - timedelta(days=days_ago)
        stamp = stamp.replace(
            hour=rng.choice([1, 2, 3, 4, 5, 8, 9, 10, 14, 16, 20]),
            minute=rng.randint(0, 59),
            second=rng.randint(0, 59),
            microsecond=0,
        )
        rows.append([job, stamp.strftime('%Y-%m-%d %H:%M:%S'), error_type, solution])

    rows.sort(key=lambda r: r[1], reverse=True)

    os.makedirs(os.path.dirname(OUTPUT), exist_ok=True)
    with open(OUTPUT, 'w', newline='', encoding='utf-8') as f:
        writer = csv.writer(f)
        writer.writerow(HEADERS)
        writer.writerows(rows)

    print('生成文件: %s, 数据量: %d' % (OUTPUT, len(rows)))
    projects = {}
    for r in rows:
        eng = r[0].split('_')[1] if '_' in r[0] else '?'
        projects[eng] = projects.get(eng, 0) + 1
    print('按子系统分布:', ', '.join('ENGINEER_%s=%d' % (k, v) for k, v in sorted(projects.items())))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
