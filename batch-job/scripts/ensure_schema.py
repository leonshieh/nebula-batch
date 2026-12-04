#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
非破坏性地准备图空间与 schema —— 用于「目标机已有 NebulaGraph 集群」的场景。

与 recreate_space.py / recreate_schema.py 的区别：
  - 那两个脚本会 DROP SPACE / DROP TAG，**会清空已有数据**；
  - 本脚本只做「不存在才创建」：空间不存在就建，tag / edge / index 用 IF NOT EXISTS，
    已有数据不受影响。

用法（importer 容器内）：
    docker compose run --rm --entrypoint python importer scripts/ensure_schema.py
"""

import sys

sys.path.insert(0, '.')

from src.services.nebula_connection import NebulaConnection
from src.services.schema_manager import SchemaManager


def space_exists(connection, session):
    result = session.execute('SHOW SPACES')
    if not result.is_succeeded():
        print('SHOW SPACES 失败: %s' % result.error_msg())
        return False
    for i in range(result.row_size()):
        vals = result.row_values(i)
        if vals and vals[0].as_string() == connection.space:
            return True
    return False


def main():
    connection = NebulaConnection('config/config.yaml')
    if not connection.connection_pool:
        print('[ensure] 无法连接图库，检查 nebula.yaml')
        return 1

    with connection.connection_pool.session_context(connection.username, connection.password) as session:
        if space_exists(connection, session):
            print('[ensure] 空间 %s 已存在，跳过创建（不会清空数据）' % connection.space)
        else:
            ddl = (
                'CREATE SPACE %s(partition_num=10, replica_factor=1, vid_type=FIXED_STRING(255))'
                % connection.space
            )
            result = session.execute(ddl)
            if not result.is_succeeded():
                print('[ensure] 创建空间失败: %s' % result.error_msg())
                return 1
            print('[ensure] 已创建空间 %s（VID=FIXED_STRING(255)），等待 schema 同步 10 秒' % connection.space)
            import time
            time.sleep(10)

    manager = SchemaManager('config/config.yaml')
    manager.create_schema()   # 内部全部是 IF NOT EXISTS，不会删数据
    print('[ensure] schema 就绪（job / project / file / job_error 及四类边）')
    return 0


if __name__ == '__main__':
    sys.exit(main())
