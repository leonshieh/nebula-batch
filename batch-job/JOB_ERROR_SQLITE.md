# job_error → sqlite 迁移与维护（链路异常统计）

把 NebulaGraph 标签 `job_error`（链路「异常统计」数据来源）迁移到本地 sqlite，
供链路异常统计界面直接读取；并提供手工维护脚本做全量导入（Nebula → sqlite）。

## 1. 排查结论（现状）

排查前先确认 `job_error` 表的实际内容：

| 项 | 结果 |
|---|---|
| Nebula 空间 | `batch_job_space` |
| 标签 `job_error` | **不存在**（`SHOW TAG` 报语法错误，`SHOW TAGS` 可见 4 个标签，无 `job_error`） |
| 记录数 | 0 条 |
| 样例数据文件 | `data/error_records/error_solutions.csv` 不存在 |
| 原因 | `apply_error_records.py` 从未成功执行（建表/导入逻辑与样例 CSV 都缺失） |

`job_error` 的 Nebula 结构与模型定义（`src/models/error_model.py`）一致：

```
job_error (
    job_name string,   -- 作业名称
    error_time string, -- 报错时间
    error_type string, -- 报错类型
    solution string    -- 处理方式
)
VID = 作业名#报错时间，job_name 建索引 job_error_name_index(job_name(255))
```

说明：`apply_error_records.py` 已把标签定义、索引、插入模板写好，但此前从未真正跑通。
本次先把 `job_error` 迁移到 sqlite，并在导入脚本里**幂等补建**标签与索引，使维护脚本可独立运行。

## 2. sqlite 表结构（与 Nebula 一致 + VID 主键）

`batch-job/data/job_error.sqlite`：

```sql
CREATE TABLE job_error (
    vid          TEXT PRIMARY KEY,   -- VID = job_name#error_time（同 Nebula）
    job_name     TEXT NOT NULL,
    project_name TEXT,               -- 所属子系统（关键：统计按子系统分组，避免「未知子系统」）
    error_time   TEXT NOT NULL,
    error_type   TEXT,
    solution     TEXT,
    imported_at  TEXT NOT NULL       -- 导入到 sqlite 的时间（操作溯源）
);
CREATE INDEX job_error_name_index ON job_error(job_name);
CREATE INDEX job_error_project_index ON job_error(project_name);
```

> 说明：SQLite 不支持 Nebula 的 `column(255)` 长度语法，索引用普通列 `job_name` 即可，语义等价。
> 旧库（无 `project_name` 列）由初始化脚本自动 `ALTER TABLE` 补列迁移。

## 3. 维护脚本（手工全量导入 Nebula → sqlite）

两个脚本，均在 `batch-job/scripts/` 下：

### 3.1 初始化建表（搭建 sqlite）

```bash
python scripts/init_job_error_sqlite.py                 # 默认 data/job_error.sqlite
python scripts/init_job_error_sqlite.py --db /path/db.sqlite
```

幂等：已存在库则复用，自动建表与索引。

### 3.2 全量导入（Nebula → sqlite，幂等覆盖）

```bash
# 在能连接 Nebula 的环境运行（需 nebula3，推荐 batch-job 镜像内）
# 示例（用仓库自带的离线 python 镜像，挂载 nebula.yaml）：
docker run --rm --entrypoint /bin/bash \
  -v "$PWD/nebula.yaml:/app/nebula.yaml:ro" \
  -v "$PWD/batch-job/scripts:/app/scripts:ro" \
  -v "$PWD/batch-job/data:/app/data" \
  nebula-importer:1.0.0 -c \
  "python scripts/import_job_error_to_sqlite.py --db data/job_error.sqlite"

# 宿主机直接跑（需 pip install -r requirements.txt 装 nebula3）
python scripts/import_job_error_to_sqlite.py
python scripts/import_job_error_to_sqlite.py --limit 20   # 试跑
python scripts/import_job_error_to_sqlite.py --db /path/db.sqlite
```

脚本行为（每次全量覆盖，幂等）：

1. 惰性建立/幂等创建 `job_error` 标签与索引（标签不存在时补建，保证 LOOKUP 可执行）；
2. `LOOKUP ON job_error` 拉取全部记录（字段带标签前缀，避免被解析为标签名）；
3. **按作业名从 `job` 标签回填所属子系统 `project_name`**（批量 `LOOKUP ON job`），避免统计出现「未知子系统」；
4. 删除本地旧表重建，写入 sqlite，记录 `imported_at`；
5. 回读校验行数、打印子系统分布与抽样，输出结果。

> 当前 Nebula `job_error` 为 0 条，首次全量导入会把 sqlite 重建为与表结构一致、0 行的空表；
> 当异常记录写入 Nebula 后，再次执行本脚本即可全量同步到 sqlite。

## 4. 验证

```bash
python3 -c "
import sqlite3
c = sqlite3.connect('batch-job/data/job_error.sqlite')
print('表:', [r[0] for r in c.execute(\"SELECT name FROM sqlite_master WHERE type='table'\")])
print('索引:', [r[0] for r in c.execute(\"SELECT name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%'\")])
print('行数:', c.execute('SELECT COUNT(*) FROM job_error').fetchone()[0])
"
```

## 5. 模拟异常数据与测试

### 5.1 模拟异常数据

已提供模拟异常记录 `batch-job/data/error_records/error_solutions.csv`，表头为 `作业名称,子系统,报错时间,报错类型,处理方式`（「子系统」列可选，缺失时按作业名前缀兜底 `job_A_... -> ENGINEER_A`），覆盖 9 条典型故障（超时、参数格式错误、依赖作业缺失、资源不足、数据格式异常）。

### 5.2 CSV 全量导入（模拟数据 -> sqlite）

导入脚本支持 `--csv` 从本地 CSV 全量覆盖导入（与 Nebula 导入一样幂等）：

```bash
python scripts/import_job_error_to_sqlite.py --csv data/error_records/error_solutions.csv
```

### 5.3 数据测试

```bash
python scripts/test_job_error_sqlite.py
# 或指定路径
python scripts/test_job_error_sqlite.py --db data/job_error.sqlite --csv data/error_records/error_solutions.csv
```

测试覆盖：表结构与索引、行数与 CSV 一致、按 VID 逐行字段一致性、VID 唯一性、关键字段非空、按作业名查询命中且字段一致。

当前模拟数据导入后测试结果：**全部通过**（9 条，唯一性 9==9，逐字段一致，按作业名查询命中）。

> 说明：模拟数据仅用于验证迁移与导入链路；生产数据应从 Nebula 经「Nebula 导入」或从真实异常记录维护，再执行全量导入同步到 sqlite。

## 6. 接入「链路异常统计」界面（后端接入方式）

sqlite 的 `job_error` 数据通过后端 `/api/errors/stats` 接入前端「异常统计」界面，接入设计如下：

### 6.1 分层

```
前端 ErrorStats.jsx  --GET /api/errors/stats-->  ErrorStatsController
                                                   -> ErrorStatsService（纯内存聚合）
                                                      -> JobErrorSource（数据来源接口）
                                                         ├─ NebulaJobErrorSource（图库 job_error）
                                                         ├─ SqliteJobErrorSource（本地 sqlite）
                                                         └─ CombinedJobErrorSource（两者合并，按 VID 去重）
```

`JobErrorSource` 约定每行 5 元：`[jobName, projectName, errorTime, errorType, solution]`。

### 6.2 数据源选择（配置）

`application.yml`：

```yaml
job_error:
  source: ${JOB_ERROR_SOURCE:both}          # nebula | sqlite | both
  db: ${JOB_ERROR_DB:/app/data/job_error.sqlite}
```

- `nebula`：仅图库（保持原行为）；
- `sqlite`：仅本地 sqlite；
- `both`（默认）：图库 + sqlite 合并，按 VID 去重、图库优先。

### 6.3 sqlite 的安装与容器可达方式

`docker-compose.yml` 新增了 `sqlite` 服务（基于 `nebula-importer` 镜像，Python 已内置 sqlite3，
**无需系统单独安装 sqlite**）。它在每次 `docker compose up` 时完成 sqlite 环境确认、建库建表、
从 CSV 全量导入 `job_error`（幂等），完成后退出；`backend` 通过
`depends_on: sqlite: condition: service_completed_successfully` 等它就绪后再启动：

```yaml
sqlite:
  image: nebula-importer:1.0.0
  container_name: nb-sqlite
  restart: "no"
  volumes:
    - ./batch-job/data:/app/data
    - ./batch-job/scripts:/app/scripts:ro
  entrypoint: ["/bin/bash", "-c", "..."]

backend:
  depends_on:
    sqlite:
      condition: service_completed_successfully
  environment:
    JOB_ERROR_SOURCE: ${JOB_ERROR_SOURCE:-both}
    JOB_ERROR_DB: ${JOB_ERROR_DB:-/app/data/job_error.sqlite}
  volumes:
    - ./batch-job/data:/app/data:ro
```

> 后端读取 sqlite 用 `sqlite-jdbc`（jar 内置 native），因此同样不需要在宿主/容器系统里安装 sqlite。

### 6.4 验证

```bash
# 启动整栈（sqlite 初始化 -> backend -> frontend）
docker compose up -d

# 查看 sqlite 初始化结果（应显示版本、建表、导入 9 条）
docker logs nb-sqlite

# 默认 both：应返回 sqlite 中的 9 条模拟异常记录
curl -s "http://127.0.0.1:8081/api/errors/stats?topN=5" | python3 -m json.tool

# 切换为仅 sqlite
JOB_ERROR_SOURCE=sqlite docker compose up -d backend
curl -s "http://127.0.0.1:8081/api/errors/stats?topN=5"
```

实测：
- `docker compose up -d` 输出顺序为 `nb-sqlite` 执行并 `Exited (0)` 后 `nb-backend` 才启动；
- `nb-sqlite` 日志含 `[sqlite] ready, version 3.46.1`、建表、`校验行数: 9`、`子系统分布: ENGINEER_A=3, ENGINEER_B=2, ENGINEER_C=2, ENGINEER_D=2`；
- `/api/errors/stats` 返回 `totalRecords=9`、`totalSubsystems=4`（`ENGINEER_A/B/C/D`，不再出现「未知子系统」），报错类型含「依赖作业缺失 3 / 资源不足 2 / 超时 2 / 参数格式错误 1 / 数据格式异常 1」；
- 周趋势按子系统分布：`ENGINEER_A=3, ENGINEER_B=1, ENGINEER_C=1, ENGINEER_D=1` 等；
- 前端代理 `http://127.0.0.1:8083/api/errors/stats` 同样返回 9 条、4 个子系统。

### 6.5 链路溯源也使用同一数据源

「链路溯源」接口 `POST /api/jobs/trace` 中的 `errorSolutions` 原先只查 Nebula 的 `job_error`
（sqlite 数据拉不到）。现已改为通过 `JobErrorQueryService` 使用统一 `JobErrorSource`（Nebula + sqlite），
按链路中出现的作业名过滤，保证「链路溯源」与「异常统计」看到的 job_error 数据一致。

实测（图库中真实存在的作业）：
- `job_A_cd_IFM_AA_245` → `errorJobCount=1`，`errorSolutions` 返回「超时 / 降低作业并发数并调大超时阈值」；
- `job_A_cd_IFM_AA_325` → 返回「参数格式错误 / 修正作业脚本参数模板校验规则」。
