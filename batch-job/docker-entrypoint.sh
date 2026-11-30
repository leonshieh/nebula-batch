#!/bin/sh
# 初始化流程（图库为外部已部署集群，通过 nebula.yaml 连接）：
#   1) 等 graphd 端口
#   2) 检查存储节点就绪（外部集群应已就绪，仅告警）
#   3) 建 space   4) 建 schema   5) 导数据   6) 核对
set -e

echo "=============================================="
echo " Nebula 批量作业数据初始化"
echo " 目标图库: 见 nebula.yaml（外部 NebulaGraph 集群）"
echo " 空间: ${NEBULA_SPACE:-batch_job_space}"
echo "=============================================="

echo "[1/6] 等待 graphd 就绪（最多 6 分钟）..."
python - <<'PY'
import sys, time
from src.services.nebula_config import load_nebula_config

cfg = load_nebula_config()
host, port = cfg['host'], cfg['port']
deadline = time.time() + 360
while time.time() < deadline:
    try:
        import socket
        s = socket.create_connection((host, port), timeout=2)
        s.close()
        print("      graphd 已就绪: %s:%s" % (host, port))
        sys.exit(0)
    except OSError:
        time.sleep(3)
print("      等待 graphd 超时", file=sys.stderr)
sys.exit(1)
PY

cd /app

echo "[2/6] 检查存储节点就绪（外部集群应已注册并 ONLINE，仅告警）..."
python - <<'PY'
import sys
from src.services.nebula_config import load_nebula_config
from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config

cfg = load_nebula_config()
c = Config()
c.max_connection_pool_size = 2
pool = ConnectionPool()
if not pool.init([(cfg['host'], cfg['port'])], c):
    print('      连接 graphd 失败', file=sys.stderr)
    sys.exit(1)
session = pool.get_session(cfg['username'], cfg['password'])

r = session.execute('SHOW HOSTS STORAGE')
online = 0
total = 0
if r.is_succeeded():
    for i in range(r.row_size()):
        vals = r.row_values(i)
        total += 1
        try:
            status = vals[2].as_string()
        except Exception:
            status = str(vals[2])
        if status == 'ONLINE':
            online += 1
if total > 0 and online == total:
    print('      存储节点已全部 ONLINE（%d/%d）' % (online, total))
else:
    print('      [警告] 存储节点未全部 ONLINE（%d/%d），CREATE SPACE 可能报 Host not enough!'
          % (online, total), file=sys.stderr)
pool.close()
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
import sys, time
from src.services.nebula_config import load_nebula_config
from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config

cfg = load_nebula_config()
c = Config()
c.max_connection_pool_size = 2
pool = ConnectionPool()
pool.init([(cfg['host'], cfg['port'])], c)
session = pool.get_session(cfg['username'], cfg['password'])
session.execute('USE %s' % cfg['space'])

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
import sys
from src.services.nebula_config import load_nebula_config
from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config

cfg = load_nebula_config()
c = Config()
c.max_connection_pool_size = 2
pool = ConnectionPool()
pool.init([(cfg['host'], cfg['port'])], c)
session = pool.get_session(cfg['username'], cfg['password'])
session.execute('USE %s' % cfg['space'])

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
pool.close()
PY

python scripts/check_space_config.py || true
echo " 数据初始化完成"
