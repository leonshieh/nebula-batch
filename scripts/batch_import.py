#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
批量导入一个目录下的调度表（.csv / .xlsx）到后台导入接口。

特点：
  - 自动按行数拆分成小文件（默认每份 4900 行数据，避开老镜像 5000 行上限）
  - 表头自动归一化：作业名/作业描述/系统编号/父作业 → 作业名称/中文名称/子系统名称/依赖作业
    （老版本后端只认后者，归一化后新旧都能导）
  - 两遍导入：第一遍建节点和同文件内的边；第二遍补跨文件的上游依赖
  - 幂等：重复导入是覆盖，不会产生重复节点

用法：
  # 先预览（不写库）
  python3 batch_import.py --dir ./调度表 --url http://127.0.0.1:8001 --token 你的token --dry-run

  # 正式导入
  python3 batch_import.py --dir ./调度表 --url http://127.0.0.1:8001 --token 你的token

  # 只导一次（不补第二遍）
  python3 batch_import.py --dir ./调度表 --url ... --token ... --one-pass

  # 每份行数调整（默认 4900）
  python3 batch_import.py --dir ./调度表 --url ... --token ... --chunk 4000

依赖：CSV 只用标准库；.xlsx 需要 openpyxl（pip install openpyxl）
"""

import argparse
import csv
import io
import json
import os
import sys
import tempfile
import urllib.error
import urllib.request
import uuid

# 表头归一化：各种写法 → 本项目标准列名
HEADER_ALIASES = {
    '作业名': '作业名称', '作业名称': '作业名称', '作业代码': '作业名称',
    '作业描述': '中文名称', '中文名称': '中文名称', '中文名': '中文名称', '描述': '中文名称',
    '系统编号': '子系统名称', '子系统名称': '子系统名称', '子系统': '子系统名称',
    '工程名称': '子系统名称', '系统': '子系统名称',
    '父作业': '依赖作业', '依赖作业': '依赖作业', '上游作业': '依赖作业', '上游': '依赖作业',
    '前置作业': '依赖作业',
    '脚本名称': '脚本名称', '脚本': '脚本名称',
    '序号': '操作步骤序号', '操作步骤序号': '操作步骤序号', '步骤序号': '操作步骤序号',
    # 扩展列原样保留（新后端会写入，老后端会忽略）
    '主作业名': '主作业名', '是否首节点': '是否首节点',
    '告警联系人': '告警联系人', '报表日期': '报表日期',
}

REQUIRED = ('作业名称', '子系统名称')


def read_csv(path):
    for enc in ('utf-8-sig', 'gb18030', 'utf-8'):
        try:
            with open(path, 'r', encoding=enc, newline='') as f:
                return [row for row in csv.reader(f)]
        except UnicodeDecodeError:
            continue
    raise RuntimeError('无法识别文件编码：%s' % path)


def read_xlsx(path):
    try:
        import openpyxl
    except ImportError:
        raise RuntimeError('读取 %s 需要 openpyxl：pip install openpyxl，或先用 Excel 另存为 CSV' % path)
    wb = openpyxl.load_workbook(path, data_only=True, read_only=True)
    ws = wb[wb.sheetnames[0]]
    from datetime import datetime, date

    def cell(v):
        if v is None:
            return ''
        if isinstance(v, datetime):
            return v.strftime('%Y-%m-%d') if v.time().isoformat() == '00:00:00' \
                else v.strftime('%Y-%m-%d %H:%M:%S')
        if isinstance(v, date):
            return v.isoformat()
        return str(v).strip()

    rows = []
    for row in ws.iter_rows(values_only=True):
        rows.append([cell(v) for v in row])
    wb.close()
    return rows


def normalize(rows):
    """去掉空行、归一化表头、补齐缺列"""
    rows = [r for r in rows if any((c or '').strip() for c in r)]
    if not rows:
        return None, None
    head = [HEADER_ALIASES.get((c or '').strip(), (c or '').strip()) for c in rows[0]]
    body = []
    for r in rows[1:]:
        r = list(r) + [''] * (len(head) - len(r))
        body.append(r[:len(head)])
    return head, body


def post_csv(url, token, head, body, dry_run):
    buf = io.StringIO()
    w = csv.writer(buf)
    w.writerow(head)
    w.writerows(body)
    data = buf.getvalue().encode('utf-8-sig')

    boundary = '----nb%s' % uuid.uuid4().hex
    payload = (
        ('--%s\r\nContent-Disposition: form-data; name="file"; filename="import.csv"\r\n'
         'Content-Type: text/csv\r\n\r\n' % boundary).encode('utf-8')
        + data
        + ('\r\n--%s--\r\n' % boundary).encode('utf-8')
    )
    full = '%s/api/admin/import/jobs?dryRun=%s' % (url.rstrip('/'), 'true' if dry_run else 'false')
    req = urllib.request.Request(full, data=payload, method='POST', headers={
        'Content-Type': 'multipart/form-data; boundary=%s' % boundary,
        'X-Admin-Token': token,
    })
    try:
        with urllib.request.urlopen(req, timeout=600) as resp:
            return json.loads(resp.read().decode('utf-8'))
    except urllib.error.HTTPError as e:
        body_text = e.read().decode('utf-8', 'replace')
        try:
            return json.loads(body_text)
        except Exception:
            return {'error': 'HTTP %s: %s' % (e.code, body_text[:300])}


def collect_files(root):
    out = []
    for dirpath, _, files in os.walk(root):
        for name in sorted(files):
            if name.startswith('~$') or name.startswith('.') or name.startswith('_'):
                continue
            if name.lower().endswith(('.csv', '.xlsx', '.xls')):
                out.append(os.path.join(dirpath, name))
    return sorted(out)


def load_file(path):
    if path.lower().endswith(('.xlsx', '.xls')):
        return read_xlsx(path)
    return read_csv(path)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--dir', required=True, help='调度表所在目录（递归）')
    ap.add_argument('--url', default='http://127.0.0.1:8001', help='后台地址，如 http://12.244.196.91:8001')
    ap.add_argument('--token', required=True, help='后台管理 token（.env 里的 ADMIN_TOKEN）')
    ap.add_argument('--chunk', type=int, default=4900, help='每份行数，默认 4900（老镜像上限 5000）')
    ap.add_argument('--dry-run', action='store_true', help='只校验不写库')
    ap.add_argument('--one-pass', action='store_true', help='不补第二遍')
    args = ap.parse_args()

    files = collect_files(args.dir)
    if not files:
        print('目录里没有 .csv/.xlsx：%s' % args.dir)
        return 2

    print('共 %d 个文件，每份最多 %d 行%s\n' % (
        len(files), args.chunk, '（dry-run 不写库）' if args.dry_run else ''))

    total_files = 0
    total_rows = 0
    total_vertices = 0
    total_edges = 0
    total_failed = 0
    skipped = 0
    pending = []      # 第一遍里出现缺失上游的分片，第二遍重导

    for path in files:
        rel = os.path.relpath(path, args.dir)
        try:
            rows = load_file(path)
        except Exception as e:
            print('[跳过] %s：%s' % (rel, e))
            skipped += 1
            continue

        head, body = normalize(rows)
        if head is None:
            print('[跳过] %s：空文件' % rel)
            continue
        missing_cols = [c for c in REQUIRED if c not in head]
        if missing_cols:
            print('[跳过] %s：缺少必需列 %s（表头：%s）' % (rel, missing_cols, head))
            skipped += 1
            continue

        total_rows += len(body)
        for i in range(0, len(body), args.chunk):
            part = body[i:i + args.chunk]
            total_files += 1
            res = post_csv(args.url, args.token, head, part, args.dry_run)
            if 'error' in res:
                print('[失败] %s 第 %d 片：%s' % (rel, i // args.chunk + 1, res['error']))
                total_failed += 1
                continue
            if args.dry_run:
                print('[预览] %s 第 %d 片：%s 行可导入，问题 %s' % (
                    rel, i // args.chunk + 1, res.get('validRows'), res.get('errorCount')))
                continue
            w = res.get('write', {})
            v = w.get('vertices', 0)
            d = w.get('dependencies', 0)
            total_vertices += v
            total_edges += d
            total_failed += w.get('failed', 0)
            miss = w.get('missingUpstream', [])
            if miss:
                pending.append((rel, i // args.chunk + 1, head, part))
            print('[导入] %s 第 %d 片：节点 %d / 依赖边 %d / 失败 %d / 缺失上游 %d' % (
                rel, i // args.chunk + 1, v, d, w.get('failed', 0), len(miss)))

    print('\n第一遍完成：%d 片，%d 行，节点 %d，依赖边 %d，失败 %d，待补边 %d 片' % (
        total_files, total_rows, total_vertices, total_edges, total_failed, len(pending)))

    if not args.dry_run and pending and not args.one_pass:
        print('\n第二遍：补 %d 片跨文件的上游依赖 ...' % len(pending))
        fixed = 0
        added_edges = 0
        for rel, idx, head, part in pending:
            res = post_csv(args.url, args.token, head, part, False)
            if 'error' in res:
                print('[失败] %s 第 %d 片：%s' % (rel, idx, res['error']))
                continue
            w = res.get('write', {})
            added_edges += w.get('dependencies', 0)
            miss = w.get('missingUpstream', [])
            if not miss:
                fixed += 1
            else:
                print('   %s 第 %d 片仍缺上游：%s' % (rel, idx, ', '.join(miss[:5])))
        total_edges += added_edges
        print('第二遍完成，%d 片已补齐，新增依赖边 %d' % (fixed, added_edges))
        if fixed < len(pending):
            print('提示：仍未补齐的上游说明不在你的数据里，可在后台「节点路径维护」手工建占位节点')

    print('\n汇总：文件 %d 片，数据 %d 行，节点 %d，依赖边 %d，失败 %d，跳过 %d' % (
        total_files, total_rows, total_vertices, total_edges, total_failed, skipped))
    return 0 if total_failed == 0 else 1


if __name__ == '__main__':
    sys.exit(main())
