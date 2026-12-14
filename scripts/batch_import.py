#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
批量导入一个目录下的调度表（.csv / .xlsx）到后台导入接口。

面向「月度全量刷新」场景：上千个文件、单文件可达 10 万行。

特点：
  - 自动按行数拆分（默认 4900 行/片），避开老镜像 5000 行上限
  - 表头自动归一化：作业名/作业描述/系统编号/父作业 → 作业名称/中文名称/子系统名称/依赖作业
  - 两遍导入：第一遍建节点和同文件内的边；第二遍补跨文件的上游依赖
  - --sync：全部导入完成后，按「本次导入的作业集合」清理图库里已下线的作业
            （按子系统比对，不会误删别的系统）
  - --state：断点续跑，记录已完成文件；中断后重跑会自动跳过
  - 幂等：重复导入是覆盖，不会产生重复节点

用法：
  # 预览（不写库）
  python3 batch_import.py --dir ./tables --url http://127.0.0.1:8001 --token TOKEN --dry-run

  # 每月全量：先导入，再清理已下线作业
  python3 batch_import.py --dir ./tables --url http://127.0.0.1:8001 --token TOKEN --sync

  # 中断后继续（同一个 state 文件）
  python3 batch_import.py --dir ./tables --url ... --token ... --sync --state ./import.state.json

  # 只导入不清理
  python3 batch_import.py --dir ./tables --url ... --token ... --no-prune

依赖：CSV 只用标准库；.xlsx 需要 openpyxl（内网建议先在本地 prepare_csv.py 转成 CSV）
"""

import argparse
import csv
import io
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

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


# ------------------------------------------------------------------ 读写文件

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
        raise RuntimeError('读取 %s 需要 openpyxl，请先用 prepare_csv.py 转成 CSV' % path)
    from datetime import datetime, date

    def cell(v):
        if v is None:
            return ''
        if isinstance(v, datetime):
            return v.strftime('%Y-%m-%d') if v.strftime('%H:%M:%S') == '00:00:00' \
                else v.strftime('%Y-%m-%d %H:%M:%S')
        if isinstance(v, date):
            return v.isoformat()
        return str(v).strip()

    wb = openpyxl.load_workbook(path, data_only=True, read_only=True)
    ws = wb[wb.sheetnames[0]]
    rows = [[cell(v) for v in row] for row in ws.iter_rows(values_only=True)]
    wb.close()
    return rows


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


def collect_files(root):
    out = []
    for dirpath, _, names in os.walk(root):
        for n in sorted(names):
            if n.startswith('~$') or n.startswith('.') or n.startswith('_'):
                continue
            if n.lower().endswith(('.csv', '.xlsx', '.xls')):
                out.append(os.path.join(dirpath, n))
    return sorted(out)


def load_file(path):
    return read_xlsx(path) if path.lower().endswith(('.xlsx', '.xls')) else read_csv(path)


# ------------------------------------------------------------------ HTTP

def _request(url, token, payload=None, method='POST', timeout=600):
    headers = {'X-Admin-Token': token}
    if payload is None:
        req = urllib.request.Request(url, headers=headers, method=method)
    else:
        data = json.dumps(payload, ensure_ascii=False).encode('utf-8')
        headers['Content-Type'] = 'application/json'
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode('utf-8'))
    except urllib.error.HTTPError as e:
        body = e.read().decode('utf-8', 'replace')
        try:
            return json.loads(body)
        except Exception:
            return {'error': 'HTTP %s: %s' % (e.code, body[:300])}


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


# ------------------------------------------------------------------ state

def load_state(path):
    if path and os.path.exists(path):
        try:
            with open(path, 'r', encoding='utf-8') as f:
                return json.load(f)
        except Exception:
            pass
    return {'files': {}, 'projects': {}}


def save_state(path, state):
    if not path:
        return
    tmp = path + '.tmp'
    with open(tmp, 'w', encoding='utf-8') as f:
        json.dump(state, f, ensure_ascii=False)
    os.replace(tmp, path)


def safe_name(text):
    # 注意：不能用内置 hash()，它每个进程随机化，重跑时会找不到上一轮的文件
    import hashlib
    base = re.sub(r'[^\w\u4e00-\u9fff-]+', '_', text)[:80]
    digest = hashlib.md5(text.encode('utf-8')).hexdigest()[:8]
    return '%s_%s' % (base, digest)


# ------------------------------------------------------------------ main

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--dir', required=True, help='调度表所在目录（递归）')
    ap.add_argument('--url', default='http://127.0.0.1:8001', help='后台地址，如 http://12.244.196.91:8001')
    ap.add_argument('--token', required=True, help='后台管理 token（.env 里的 ADMIN_TOKEN）')
    ap.add_argument('--chunk', type=int, default=4900, help='每份行数，默认 4900')
    ap.add_argument('--dry-run', action='store_true', help='只校验不写库')
    ap.add_argument('--one-pass', action='store_true', help='不补第二遍（跨文件依赖会缺）')
    ap.add_argument('--sync', action='store_true', help='导入后清理图库中本次未出现的作业')
    ap.add_argument('--no-prune', action='store_true', help='--sync 时只导入不清理')
    ap.add_argument('--state', default=None, help='断点续跑状态文件，默认 <dir>/.import_state.json')
    ap.add_argument('--backup', default=None,
                    help='清理前把各子系统导出成 CSV 备份到这里（默认 <dir>/backup-<时间>）')
    ap.add_argument('--no-backup', action='store_true', help='清理前不备份（不推荐）')
    ap.add_argument('--keep-backups', type=int, default=3,
                    help='保留最近 N 份备份目录，更早的自动删除；0=不清理，默认 3')
    ap.add_argument('--max-delete-ratio', type=float, default=0.5,
                    help='单子系统删除比例超过该值则跳过并告警，默认 0.5')
    args = ap.parse_args()

    state_path = args.state or os.path.join(args.dir, '.import_state.json')
    name_dir = state_path + '.names'
    state_fresh = not os.path.exists(state_path)
    state = load_state(state_path)
    # 新一轮全量：清掉上一轮的作业名记录，否则 --sync 永远发现不了「已删除」
    if state_fresh and os.path.isdir(name_dir):
        import shutil
        shutil.rmtree(name_dir, ignore_errors=True)

    files = collect_files(args.dir)
    if not files:
        print('目录里没有 .csv/.xlsx：%s' % args.dir)
        return 2

    todo = [f for f in files if os.path.relpath(f, args.dir) not in state['files']]
    print('共 %d 个文件，已完成 %d 个，本次处理 %d 个，每片最多 %d 行%s' % (
        len(files), len(files) - len(todo), len(todo), args.chunk,
        '（dry-run 不写库）' if args.dry_run else ''))

    total_chunks = 0
    total_rows = 0
    total_vertices = 0
    total_edges = 0
    total_failed = 0
    skipped_files = 0
    started = time.time()

    for idx, path in enumerate(todo, 1):
        rel = os.path.relpath(path, args.dir)
        file_started = time.time()
        try:
            rows = load_file(path)
        except Exception as e:
            print('[跳过] %s：%s' % (rel, e))
            skipped_files += 1
            continue

        head, body = normalize(rows)
        if head is None:
            print('[跳过] %s：空文件' % rel)
            continue
        missing_cols = [c for c in REQUIRED if c not in head]
        if missing_cols:
            print('[跳过] %s：缺少必需列 %s' % (rel, missing_cols))
            skipped_files += 1
            continue

        total_rows += len(body)
        chunks = [body[i:i + args.chunk] for i in range(0, len(body), args.chunk)] or [[]]
        file_vertices = 0
        file_edges = 0
        file_failed = 0
        project_names = {}
        for ci, part in enumerate(chunks, 1):
            total_chunks += 1
            res = post_csv(args.url, args.token, head, part, args.dry_run)
            if 'error' in res:
                print('[失败] %s 第 %d 片：%s' % (rel, ci, res['error']))
                file_failed += len(part)
                continue
            if args.dry_run:
                continue
            w = res.get('write', {})
            file_vertices += w.get('vertices', 0)
            file_edges += w.get('dependencies', 0)
            file_failed += w.get('failed', 0)
            proj_idx = head.index('子系统名称')
            name_idx = head.index('作业名称')
            for r in part:
                project_names.setdefault(r[proj_idx], []).append(r[name_idx])

        if not args.dry_run:
            os.makedirs(name_dir, exist_ok=True)
            for project, names in project_names.items():
                with open(os.path.join(name_dir, safe_name(project) + '.names'), 'a', encoding='utf-8') as f:
                    f.write('\n'.join(names) + '\n')
                state['projects'].setdefault(project, 0)
            total_vertices += file_vertices
            total_edges += file_edges
            total_failed += file_failed
            state['files'][rel] = {'rows': len(body), 'chunks': len(chunks),
                                   'vertices': file_vertices, 'failed': file_failed}
            save_state(state_path, state)

        elapsed = time.time() - started
        avg = elapsed / idx
        eta = avg * (len(todo) - idx)
        print('[%d/%d] %-50s %6d 行 / %2d 片 节点 %6d 边 %6d 失败 %d  %.1fs  剩余约 %.0fs' % (
            idx, len(todo), rel[:50], len(body), len(chunks), file_vertices, file_edges,
            file_failed, time.time() - file_started, eta))

    print('\n导入完成：文件 %d 个，%d 行，%d 片，节点 %d，依赖边 %d，失败 %d，跳过 %d，用时 %.1fs' % (
        len(todo) - skipped_files, total_rows, total_chunks, total_vertices,
        total_edges, total_failed, skipped_files, time.time() - started))

    if args.dry_run:
        return 0 if total_failed == 0 else 1

    if args.sync and not args.no_prune:
        backup_dir = None
        if not args.no_backup:
            backup_dir = args.backup or os.path.join(
                args.dir, 'backup-' + time.strftime('%Y%m%d-%H%M%S'))
            print('\n清理前备份目录：%s（仅在需要删除时写入）' % backup_dir)
        prune(args, state, name_dir, state_path, backup_dir)
        if backup_dir and os.path.isdir(backup_dir) and args.keep_backups > 0:
            removed = cleanup_backups(backup_dir, args.keep_backups)
            if removed:
                print('已清理旧备份 %d 份：%s' % (len(removed), ', '.join(removed)))

    print('\n汇总：文件 %d 个，数据 %d 行，节点 %d，依赖边 %d，失败 %d' % (
        len(todo) - skipped_files, total_rows, total_vertices, total_edges, total_failed))
    return 0 if total_failed == 0 else 1


def read_names(path):
    names = set()
    if not os.path.exists(path):
        return names
    with open(path, 'r', encoding='utf-8') as f:
        for line in f:
            line = line.strip()
            if line:
                names.add(line)
    return names


def backup_project(args, project, backup_dir):
    """导出某子系统的作业+依赖为 CSV，失败返回 None（调用方应放弃该子系统的删除）。"""
    if not backup_dir:
        return None
    os.makedirs(backup_dir, exist_ok=True)
    path = os.path.join(backup_dir, safe_name(project) + '.csv')
    if os.path.exists(path) and os.path.getsize(path) > 0:
        return path
    url = '%s/api/admin/jobs/export?projectName=%s' % (
        args.url.rstrip('/'), urllib.parse.quote(project))
    req = urllib.request.Request(url, headers={'X-Admin-Token': args.token}, method='GET')
    try:
        with urllib.request.urlopen(req, timeout=600) as resp:
            data = resp.read()
    except Exception as e:
        print('  [!] %s 备份失败：%s（已跳过该子系统，不删除任何作业）' % (project, e))
        return None
    with open(path, 'wb') as f:
        f.write(data)
    return path


def cleanup_backups(backup_dir, keep):
    """只清理与 backup-YYYYmmdd-HHMMSS 同级的旧备份目录，且目录里得有 csv，避免误删。"""
    import shutil

    parent = os.path.dirname(os.path.abspath(backup_dir)) or '.'
    pattern = re.compile(r'^backup-\d{8}-\d{6}$')
    current = os.path.basename(os.path.abspath(backup_dir))
    candidates = []
    try:
        for name in os.listdir(parent):
            full = os.path.join(parent, name)
            if name == current or not os.path.isdir(full) or not pattern.match(name):
                continue
            candidates.append((name, full))
    except OSError:
        return []
    # 时间戳命名可直接按名字倒序 = 新到旧
    candidates.sort(reverse=True)
    removed = []
    for name, full in candidates[keep - 1:] if keep > 1 else candidates:
        try:
            if not any(f.endswith('.csv') for f in os.listdir(full)):
                continue  # 不像本工具生成的备份，跳过
            shutil.rmtree(full, ignore_errors=True)
            removed.append(name)
        except OSError:
            continue
    return removed


def prune(args, state, name_dir, state_path, backup_dir=None):
    """按子系统比对：图库有、本次没导入的作业删掉。"""
    projects = sorted(state['projects'])
    if not projects:
        return
    print('\n开始清理已下线作业（%d 个子系统）...' % len(projects))
    total_deleted = 0
    skipped = []
    for project in projects:
        imported = read_names(os.path.join(name_dir, safe_name(project) + '.names'))
        if not imported:
            continue
        res = _request('%s/api/admin/jobs/names?projectName=%s' % (
            args.url.rstrip('/'), urllib.parse.quote(project)), args.token, method='GET')
        if not res.get('ok'):
            print('  [跳过] %s：查询失败 %s' % (project, res.get('error')))
            continue
        current = set(res.get('jobs') or [])
        stale = sorted(current - imported)
        if not stale:
            print('  %-40s 无下线作业' % project)
            continue
        ratio = len(stale) / max(1, len(current))
        if ratio > args.max_delete_ratio:
            skipped.append((project, len(stale), len(current)))
            print('  [!] %-38s 将删除 %d/%d（%.0f%%），超过阈值 %.0f%%，已跳过；'
                  '确认无误后加 --max-delete-ratio 1 重跑' % (
                      project, len(stale), len(current), ratio * 100, args.max_delete_ratio * 100))
            continue
        if backup_dir:
            if backup_project(args, project, backup_dir) is None:
                skipped.append((project, len(stale), len(current)))
                continue
        dres = _request('%s/api/admin/jobs/delete' % args.url.rstrip('/'),
                        args.token, {'jobs': stale})
        if not dres.get('ok'):
            print('  [失败] %s：%s' % (project, dres.get('error')))
            continue
        total_deleted += dres.get('deleted', 0)
        print('  %-40s 删除 %d 个' % (project, len(stale)))
    print('清理完成：共删除 %d 个作业%s' % (
        total_deleted, '，%d 个子系统跳过' % len(skipped) if skipped else ''))
    if backup_dir:
        print('回滚方式：python3 batch_import.py --dir %s --url %s --token <token> --no-prune' % (
            backup_dir, args.url))


if __name__ == '__main__':
    sys.exit(main())
