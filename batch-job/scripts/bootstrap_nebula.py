#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
等待本地 NebulaGraph 就绪，并把 storaged 注册进 meta（幂等）。

为什么需要这一步：
  单机 compose 起的 storaged 会自己向 meta 报到，但 meta 侧的 host 表可能还没
  出现 ONLINE 的存储节点；此时 CREATE SPACE 会报 `Host not enough!`。
  本脚本轮询 SHOW HOSTS，必要时执行 ADD HOSTS，再等到全部 ONLINE。

用法（在 importer 容器里执行）：
    docker compose --profile init run --rm --entrypoint python importer scripts/bootstrap_nebula.py
"""

import sys
import time

sys.path.insert(0, '.')

from nebula3.Config import Config
from nebula3.gclient.net import ConnectionPool

from src.services.nebula_config import load_nebula_config

STORAGE_PORT = 9779


def connect():
    cfg = load_nebula_config()
    pool = ConnectionPool()
    conf = Config()
    conf.max_connection_pool_size = 2
    if not pool.init([(cfg['host'], cfg['port'])], conf):
        return None, None
    session = pool.get_session(cfg['username'], cfg['password'])
    return pool, session


def hosts_status(session):
    """返回 [(host, port, status)]，兼容不同版本的列顺序。"""
    rs = session.execute('SHOW HOSTS')
    rows = []
    if not rs.is_succeeded():
        return rows
    for i in range(rs.row_size()):
        vals = rs.row_values(i)
        if len(vals) < 3:
            continue
        host = vals[0].as_string() if hasattr(vals[0], 'as_string') else str(vals[0])
        try:
            port = int(vals[1].as_int())
        except Exception:
            port = 0
        status = vals[2].as_string() if hasattr(vals[2], 'as_string') else str(vals[2])
        rows.append((host, port, status))
    return rows


def main():
    deadline = time.time() + 300
    pool = session = None
    while time.time() < deadline:
        pool, session = connect()
        if session is not None:
            break
        time.sleep(3)

    if session is None:
        print('[bootstrap] 300s 内连不上 graphd，放弃', file=sys.stderr)
        return 1

    print('[bootstrap] graphd 已连通，等待存储节点上线...')
    added = set()
    start = time.time()
    while time.time() < deadline:
        rows = hosts_status(session)
        storage = [(h, p, s) for (h, p, s) in rows if p == STORAGE_PORT]
        online = [r for r in storage if r[2].upper() == 'ONLINE']

        if online and len(online) == len(storage):
            print('[bootstrap] 存储节点已全部 ONLINE: %s' % ', '.join('%s:%d' % (h, p) for (h, p, _) in online))
            pool.close()
            return 0

        if not storage:
            target = 'storaged0:%d' % STORAGE_PORT
            if target not in added:
                rs = session.execute('ADD HOSTS "%s":%d' % ('storaged0', STORAGE_PORT))
                print('[bootstrap] ADD HOSTS %s -> %s' % (target, 'OK' if rs.is_succeeded() else rs.error_msg()))
                added.add(target)
        else:
            print('[bootstrap] 当前状态: %s' % ', '.join('%s:%d=%s' % r for r in storage))
            if time.time() - start > 90 and not added:
                print('[bootstrap] 提示：存储节点一直 OFFLINE，单容器重启 storaged 后可能不会自动回 ONLINE，'
                      '请整栈重启：docker compose -f docker-compose.yml -f docker-compose.nebula.yml restart',
                      file=sys.stderr)

        time.sleep(5)

    print('[bootstrap] 存储节点长时间未全 ONLINE', file=sys.stderr)
    if pool:
        pool.close()
    return 1


if __name__ == '__main__':
    raise SystemExit(main())
