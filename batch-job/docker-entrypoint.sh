#!/bin/sh
# 初始化流程：
#   1) 等 graphd 端口
#   2) 注册 storaged 并等待 ONLINE（Nebula 3.x 必须 ADD HOSTS，否则 CREATE SPACE 报 Host not enough!）
#   3) 建 space   4) 建 schema   5) 导数据   6) 核对
set -e

HOST="${NEBULA_HOST:-graphd}"
PORT="${NEBULA_PORT:-9669}"

echo "=============================================="
echo " Nebula 批量作业数据初始化"
echo " 目标图库: ${HOST}:${PORT}  空间: ${NEBULA_SPACE:-batch_job_space}"
echo " 存储节点: ${STORAGE_HOST:-storaged}:${STORAGE_PORT:-9779}"
echo "=============================================="

echo "[1/6] 等待 graphd 就绪（最多 6 分钟）..."
python - "$HOST" "$PORT" <<'PY'
import socket, sys, time
host, port = sys.argv[1], int(sys.argv[2])
deadline = time.time() + 360
while time.time() < deadline:
    try:
        s = socket.create_connection((host, port), timeout=2)
        s.close()
        print("      graphd 已就绪")
        sys.exit(0)
    except OSError:
        time.sleep(3)
print("      等待 graphd 超时", file=sys.stderr)
sys.exit(1)
PY

cd /app

echo "[2/6] 注册 storaged 并等待其上线..."
python - <<'PY'
import os, sys, time

from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config

host = os.environ.get('NEBULA_HOST', 'graphd')
port = int(os.environ.get('NEBULA_PORT', '9669'))
s_host = os.environ.get('STORAGE_HOST', 'storaged')
s_port = int(os.environ.get('STORAGE_PORT', '9779'))
user = os.environ.get('NEBULA_USER', 'root')
pwd = os.environ.get('NEBULA_PASSWORD', 'nebula')

cfg = Config()
cfg.max_connection_pool_size = 2
pool = ConnectionPool()
if not pool.init([(host, port)], cfg):
    print('      连接 graphd 失败', file=sys.stderr)
    sys.exit(1)
session = pool.get_session(user, pwd)

target = '"%s":%d' % (s_host, s_port)

# NebulaGraph 3.x：storage 主机必须显式注册，否则 CREATE SPACE 会报 Host not enough!
r = session.execute('ADD HOSTS %s' % target)
msg = ''
try:
    msg = r.error_msg()
except Exception:
    msg = 'unknown'
if r.is_succeeded():
    print('      ADD HOSTS %s -> OK' % target)
elif 'Existed' in msg:
    print('      ADD HOSTS %s -> 已注册（忽略）' % target)
else:
    print('      ADD HOSTS %s -> %s' % (target, msg))

deadline = time.time() + 240
while time.time() < deadline:
    r = session.execute('SHOW HOSTS STORAGE')
    if r.is_succeeded():
        for i in range(r.row_size()):
            vals = r.row_values(i)
            try:
                status = vals[2].as_string()
            except Exception:
                status = str(vals[2])
            if status == 'ONLINE':
                print('      storaged ONLINE')
                sys.exit(0)
    time.sleep(3)

print('      storaged 未在 4 分钟内上线', file=sys.stderr)
sys.exit(1)
PY

echo "[3/6] 重建图空间（VID=FIXED_STRING(255)）..."
attempt=1
until python scripts/recreate_space.py; do
    if [ "$attempt" -ge 6 ]; then
        echo "      [错误] 创建图空间重试 6 次仍失败，退出" >&2
        exit 1
    fi
    echo "      第 ${attempt} 次失败，15 秒后重试"
    attempt=$((attempt + 1))
    sleep 15
done

echo "[4/6] 重建 Schema（Tag / Edge / Index）..."
sleep 5
python scripts/recreate_schema.py

# 异常处理表（job_error）：建标签/索引并导入样例处置记录，可重复执行
echo "[4/6] 导入批量作业异常处理表（job_error）..."
python scripts/apply_error_records.py || echo "      [警告] 异常处理表导入失败，链路检索将不带处置方案"

# 索引必须在导入数据前完成构建；否则 MATCH 查不到数据（跨系统依赖会全部跳过）。
# 同时刚建好的空间分区 leader 需要时间就绪，过早 INSERT 会静默失败。
echo "[4/6] 等待索引构建完成 + 分区就绪..."
python - <<'PY'
import os, sys, time

from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config

cfg = Config()
cfg.max_connection_pool_size = 2
pool = ConnectionPool()
pool.init([(os.environ.get('NEBULA_HOST', 'graphd'),
            int(os.environ.get('NEBULA_PORT', '9669')))], cfg)
session = pool.get_session(os.environ.get('NEBULA_USER', 'root'),
                           os.environ.get('NEBULA_PASSWORD', 'nebula'))
session.execute('USE %s' % os.environ.get('NEBULA_SPACE', 'batch_job_space'))

tag_indexes = ['job_name_index', 'job_project_name_index', 'project_name_index', 'file_name_index']
edge_indexes = ['input_file_index', 'output_file_index', 'depends_on_job_index', 'belongs_to_index']

for name in tag_indexes:
    session.execute('REBUILD TAG INDEX %s' % name)
for name in edge_indexes:
    session.execute('REBUILD EDGE INDEX %s' % name)
print('      已触发索引重建')

deadline = time.time() + 180
while time.time() < deadline:
    ok = True
    for stmt in ('SHOW TAG INDEX STATUS', 'SHOW EDGE INDEX STATUS'):
        r = session.execute(stmt)
        if not r.is_succeeded():
            ok = False
            continue
        for i in range(r.row_size()):
            vals = r.row_values(i)
            status = ''
            if len(vals) > 0:
                last = vals[-1]
                try:
                    status = last.as_string()
                except Exception:
                    status = str(last)
            if 'FINISHED' not in status.upper():
                ok = False
    if ok:
        print('      索引已 FINISHED')
        break
    time.sleep(5)
else:
    print('      索引状态未全部 FINISHED，继续尝试导入')

# 给分区 leader 选举留出时间
time.sleep(20)
PY

echo "[5/6] 导入数据（约 4000 作业 + 1 万文件关系，需要几分钟）..."
python scripts/import_mock_data.py

# 空间刚就绪时首批 INSERT 可能因分区未就绪而失败；INSERT 是覆盖语义，
# 再跑一遍即可补齐（幂等），代价约 2 分钟。
echo "[5/6] 二次导入（补齐首轮因分区未就绪丢失的边）..."
sleep 10
python scripts/import_mock_data.py

echo "[6/6] 数据核对 + 空间配置："
python - <<'PY'
import os, sys

from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config

cfg = Config()
cfg.max_connection_pool_size = 2
pool = ConnectionPool()
pool.init([(os.environ.get('NEBULA_HOST', 'graphd'),
            int(os.environ.get('NEBULA_PORT', '9669')))], cfg)
session = pool.get_session(os.environ.get('NEBULA_USER', 'root'),
                           os.environ.get('NEBULA_PASSWORD', 'nebula'))
session.execute('USE %s' % os.environ.get('NEBULA_SPACE', 'batch_job_space'))

checks = [
    ('job 节点', 'LOOKUP ON job YIELD id(vertex) AS x'),
    ('project 节点', 'LOOKUP ON project YIELD id(vertex) AS x'),
    ('file 节点', 'LOOKUP ON file YIELD id(vertex) AS x'),
    ('BELONGS_TO 边', 'LOOKUP ON BELONGS_TO YIELD src(edge) AS s, dst(edge) AS d'),
    ('DEPENDS_ON_JOB 边', 'LOOKUP ON DEPENDS_ON_JOB YIELD src(edge) AS s, dst(edge) AS d'),
    ('INPUT_FILE 边', 'LOOKUP ON INPUT_FILE YIELD src(edge) AS s, dst(edge) AS d'),
    ('OUTPUT_FILE 边', 'LOOKUP ON OUTPUT_FILE YIELD src(edge) AS s, dst(edge) AS d'),
]
failed = 0
for label, q in checks:
    r = session.execute(q)
    n = r.row_size() if r.is_succeeded() else -1
    print('      %-18s %s' % (label, n if n >= 0 else 'ERROR'))
    if n <= 0:
        failed += 1

if failed:
    print('      [警告] 有 %d 项为空，请检查上面的导入日志' % failed, file=sys.stderr)
PY

python scripts/check_space_config.py || true
echo " 数据初始化完成"
