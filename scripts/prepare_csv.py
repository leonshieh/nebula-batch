#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
在「有 openpyxl / pandas 的电脑」上运行：把一批 .xlsx 调度表转成可直接导入的 CSV 分片。

做三件事：
  1. 递归读取目录下所有 .xlsx / .xls（也支持 .csv 原样透传）
  2. 表头归一化：作业名/作业描述/系统编号/父作业 → 作业名称/中文名称/子系统名称/依赖作业
     （老版本后端只认后者，归一化后新旧版本都能导）
  3. 按行数切分，每片默认 4900 行数据 + 1 行表头，避开老镜像 5000 行上限

产物：
  输出目录/
    ├── 系统A__part001.csv
    ├── 系统A__part002.csv
    ├── sub/系统B__part001.csv
    └── _manifest.csv          每个源文件 → 片数、行数

用法：
  python3 prepare_csv.py --dir ./调度表 --out ./import_csv
  python3 prepare_csv.py --dir ./调度表 --out ./import_csv --chunk 4000
  python3 prepare_csv.py --dir ./调度表 --out ./import_csv --sheet 1     # 指定工作表序号（从 1 开始）

依赖：openpyxl（pip install openpyxl）；没有 openpyxl 时尝试 pandas。
"""

import argparse
import csv
import os
import sys

HEADER_ALIASES = {
    '作业名': '作业名称', '作业名称': '作业名称', '作业代码': '作业名称',
    '作业描述': '中文名称', '中文名称': '中文名称', '中文名': '中文名称', '描述': '中文名称',
    '系统编号': '子系统名称', '子系统名称': '子系统名称', '子系统': '子系统名称',
    '工程名称': '子系统名称', '系统': '子系统名称',
    '父作业': '依赖作业', '依赖作业': '依赖作业', '上游作业': '依赖作业', '上游': '依赖作业',
    '前置作业': '依赖作业',
    '脚本名称': '脚本名称', '脚本': '脚本名称',
    '序号': '操作步骤序号', '操作步骤序号': '操作步骤序号', '步骤序号': '操作步骤序号',
    '主作业名': '主作业名', '是否首节点': '是否首节点',
    '告警联系人': '告警联系人', '报表日期': '报表日期',
}

REQUIRED = ('作业名称', '子系统名称')


def cell_text(v):
    if v is None:
        return ''
    from datetime import datetime, date
    if isinstance(v, datetime):
        return v.strftime('%Y-%m-%d') if v.strftime('%H:%M:%S') == '00:00:00' \
            else v.strftime('%Y-%m-%d %H:%M:%S')
    if isinstance(v, date):
        return v.isoformat()
    return str(v).strip()


def read_xlsx(path, sheet_index):
    """优先 openpyxl，失败退到 pandas"""
    try:
        import openpyxl
        wb = openpyxl.load_workbook(path, data_only=True, read_only=True)
        ws = wb.worksheets[sheet_index - 1] if 0 < sheet_index <= len(wb.worksheets) else wb.worksheets[0]
        rows = [[cell_text(v) for v in row] for row in ws.iter_rows(values_only=True)]
        wb.close()
        return rows
    except ImportError:
        pass

    try:
        import pandas as pd
        df = pd.read_excel(path, sheet_name=sheet_index - 1, dtype=str).fillna('')
        return [list(df.columns)] + df.values.tolist()
    except ImportError:
        raise RuntimeError('需要 openpyxl 或 pandas：pip install openpyxl')


def read_csv(path):
    for enc in ('utf-8-sig', 'gb18030', 'utf-8'):
        try:
            with open(path, 'r', encoding=enc, newline='') as f:
                return [row for row in csv.reader(f)]
        except UnicodeDecodeError:
            continue
    raise RuntimeError('无法识别编码：%s' % path)


def normalize(rows):
    rows = [r for r in rows if any((c or '').strip() for c in r)]
    if not rows:
        return None, None
    head = [HEADER_ALIASES.get((c or '').strip(), (c or '').strip()) for c in rows[0]]
    body = []
    for r in rows[1:]:
        r = list(r) + [''] * (len(head) - len(r))
        body.append(r[:len(head)])
    return head, body


def write_csv(path, head, body):
    os.makedirs(os.path.dirname(path) or '.', exist_ok=True)
    with open(path, 'w', newline='', encoding='utf-8-sig') as f:
        w = csv.writer(f)
        w.writerow(head)
        w.writerows(body)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--dir', required=True, help='源目录（递归）')
    ap.add_argument('--out', required=True, help='输出目录')
    ap.add_argument('--chunk', type=int, default=4900, help='每片行数，默认 4900')
    ap.add_argument('--sheet', type=int, default=1, help='xlsx 读第几个工作表，默认第 1 个')
    args = ap.parse_args()

    files = []
    for dirpath, _, names in os.walk(args.dir):
        for n in sorted(names):
            if n.startswith('~$') or n.startswith('.'):
                continue
            if n.lower().endswith(('.xlsx', '.xls', '.csv')):
                files.append(os.path.join(dirpath, n))
    if not files:
        print('目录里没有 .xlsx/.csv：%s' % args.dir)
        return 2

    os.makedirs(args.out, exist_ok=True)
    manifest = []
    ok_chunks = 0
    total_rows = 0
    skipped = []

    for path in sorted(files):
        rel = os.path.relpath(path, args.dir)
        try:
            rows = read_csv(path) if path.lower().endswith('.csv') else read_xlsx(path, args.sheet)
        except Exception as e:
            print('[跳过] %s：%s' % (rel, e))
            skipped.append((rel, str(e)))
            continue

        head, body = normalize(rows)
        if head is None:
            print('[跳过] %s：空表' % rel)
            skipped.append((rel, '空表'))
            continue
        missing = [c for c in REQUIRED if c not in head]
        if missing:
            print('[跳过] %s：缺少必需列 %s（实际表头：%s）' % (rel, missing, head))
            skipped.append((rel, '缺少列 %s' % missing))
            continue

        stem = os.path.splitext(os.path.basename(path))[0]
        sub = os.path.dirname(rel)
        chunks = 0
        for i in range(0, len(body), args.chunk):
            part = body[i:i + args.chunk]
            chunks += 1
            name = '%s__part%03d.csv' % (stem, chunks)
            out_path = os.path.join(args.out, sub, name)
            write_csv(out_path, head, part)
        ok_chunks += chunks
        total_rows += len(body)
        manifest.append((rel, len(body), chunks,
                         ' ; '.join(sorted({r[head.index('子系统名称')] for r in body}))[:200]))
        print('[转换] %-40s %6d 行 → %d 片' % (rel, len(body), chunks))

    if manifest:
        with open(os.path.join(args.out, '_manifest.csv'), 'w', newline='', encoding='utf-8-sig') as f:
            w = csv.writer(f)
            w.writerow(['源文件', '数据行', '分片数', '涉及子系统'])
            w.writerows(manifest)

    print('\n完成：%d 个源文件 → %d 个 CSV 分片，共 %d 行' % (len(manifest), ok_chunks, total_rows))
    if skipped:
        print('跳过 %d 个文件：' % len(skipped))
        for rel, why in skipped:
            print('   - %s：%s' % (rel, why))
    print('\n输出目录：%s' % os.path.abspath(args.out))
    print('下一步：把整个目录拷到内网服务器，用 batch_import.py 导入')
    return 0 if not skipped else 1


if __name__ == '__main__':
    sys.exit(main())
