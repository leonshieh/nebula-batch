
# 数据导入与清空指南

本文档详细说明如何在 NebulaGraph 中导入和清空批量作业调度数据。

## 目录

- [前置准备](#前置准备)
- [数据文件说明](#数据文件说明)
- [完整导入流程](#完整导入流程)
- [清空数据](#清空数据)
- [验证数据](#验证数据)
- [常见问题](#常见问题)

---

## 前置准备

### 1. 环境要求

- Python 3.7+
- NebulaGraph 3.x+
- 已安装项目依赖：

```bash
pip install -r requirements.txt
```

### 2. 配置检查

脚本通过项目根目录的 `nebula.yaml` 读取 NebulaGraph 连接信息（图库为外部已部署集群）：

```yaml
# nebula.yaml（项目根目录）
nebula:
  host: 192.168.1.100   # 外部 graphd 地址
  port: 9669
  username: root
  password: nebula
  space: batch_job_space
```

> 连接配置统一在 `nebula.yaml`，脚本自动读取，**无需设 `NEBULA_HOST` 等环境变量**。
> 本机直跑与容器内运行都读同一个文件，修改后直接生效。
> （环境变量 `NEBULA_HOST/PORT/USER/PASSWORD/SPACE` 仍可临时覆盖，便于调试。）

---

## 数据文件说明

所有数据文件位于 `data/` 目录：

| 文件 | 说明 | 数量 |
|------|------|------|
| `projects.csv` | 工程节点数据 | 4个工程 |
| `ENGINEER_A_internal_jobs.csv` | 工程A内部作业 | 1000条 |
| `ENGINEER_B_internal_jobs.csv` | 工程B内部作业 | 1000条 |
| `ENGINEER_C_internal_jobs.csv` | 工程C内部作业 | 1000条 |
| `ENGINEER_D_internal_jobs.csv` | 工程D内部作业 | 1000条 |
| `cross_engineer_jobs.csv` | 工程间作业依赖 | 1000条 |

### projects.csv 格式

| 字段 | 说明 |
|------|------|
| project_name | 工程名称 |
| application_system | 应用系统名称 |

### 工程内部作业 CSV 格式

| 字段 | 说明 |
|------|------|
| 作业名称 | 作业唯一标识 |
| 子系统名称 | 所属工程名称 |
| 依赖作业 | 上游作业名称 |
| auto_start_time | 自启动时间 |
| latest_start_time | 最晚开始时间 |
| latest_end_time | 最晚结束时间 |

#### 作业名称长度要求

**重要说明**：作业名称同时作为 NebulaGraph 的 VID（Vertex ID），有严格的长度限制：

- **最大长度**：255 字符（UTF-8 编码）
- **格式规范**：当前生成格式为 `job_{工程后缀}_{作业类型}_{业务域}_{序号}`
- **示例**：
  - `job_A_exp_PRF_CUS_1` (20字符)
  - `job_C_transform_PRF_CCBS_611` (29字符)

**注意事项**：
1. 作业名称不能超过 255 字符
2. 避免使用特殊字符（建议仅使用字母、数字、下划线）
3. 作业名称在整个图空间中必须唯一
4. 如需更改 VID 长度限制，需要重新创建空间

**扩展 VID 长度**：
如需支持更长的 VID，可使用 `scripts/recreate_space.py` 重新创建空间，当前已配置为 FIXED_STRING(255)。

### 工程间作业 CSV 格式

| 字段 | 说明 |
|------|------|
| 上游作业名称 | 依赖的上游作业 |
| 本作业名称 | 当前作业名称 |
| 上游发送的文件名称 | 可选，上游发送的文件名 |
| 本系统接收的文件名称 | 可选，本地接收的文件名 |

---

## 检查和配置空间

### 查看当前空间配置

运行以下脚本查看 NebulaGraph 空间的当前配置（包括 VID 类型和长度限制）：

```bash
python scripts/check_space_config.py
```

### 扩展 VID 长度

如果需要支持更长的作业名称（最多 255 字符），可重新创建空间：

```bash
python scripts/recreate_space.py
```

此脚本会：
1. 删除旧空间（如存在）
2. 创建新空间，VID 类型配置为 `FIXED_STRING(255)`
3. 等待 Schema 同步完成

**注意**：重新创建空间会删除所有数据，需要重新导入。

### 完整重新导入流程（含空间配置）

如需完整重新创建空间、Schema 并导入数据，按以下顺序执行：

```bash
# 1. 重新创建空间（扩展 VID 长度）
python scripts/recreate_space.py

# 2. 重新创建 Schema
python scripts/recreate_schema.py

# 3. 导入数据
python scripts/import_mock_data.py

# 4. 验证数据
python scripts/simple_validate.py
```

---

## 完整导入流程

### 方式一：快速导入（推荐）

如果 Schema 已存在，直接导入数据：

```bash
cd d:\prj\nebula-batch-job
python scripts/import_mock_data.py
```

### 方式二：完整重新导入

如果需要重新创建 Schema 并导入数据：

#### 步骤 1：重新创建 Schema

```bash
python scripts/recreate_schema.py
```

此脚本会：
1. 删除旧的 Schema（索引、边、标签）
2. 创建新的 Schema（标签、边、索引）
3. 等待 Schema 同步完成

#### 步骤 2：导入数据

```bash
python scripts/import_mock_data.py
```

导入流程：
1. 导入工程节点（4个）
2. 导入作业节点（4000个）
3. 导入作业属于工程关系（4000个）
4. 导入工程内部依赖关系（3600个）
5. 导入工程间依赖关系（1000个）

---

## 清空数据

### 方式一：仅清空数据（保留 Schema）

如果只想清空数据但保留 Schema 结构：

```bash
python scripts/clear_data.py
```

此脚本会：
1. 删除所有边（DEPENDS_ON_JOB、BELONGS_TO 等）
2. 删除所有节点

### 方式二：完全删除 Schema

如果需要删除整个 Schema（包括标签和边类型）：

```bash
python scripts/drop_schema.py
```

---

## 验证数据

导入完成后，运行验证脚本检查数据：

```bash
python scripts/simple_validate.py
```

验证内容：
- 工程节点数量
- 作业节点数量
- 边关系数量
- 随机抽取节点详情验证

---

## 常见问题

### Q1: 导入失败，提示 Tag 不存在

**原因**: Schema 未创建或未同步完成

**解决**:
```bash
# 重新创建 Schema
python scripts/recreate_schema.py
# 等待几秒后再导入
python scripts/import_mock_data.py
```

### Q2: 数据导入成功但查询不到

**原因**: 可能是索引未创建或查询语句有误

**解决**:
- 确认 Schema 创建成功
- 使用 `simple_validate.py` 验证数据
- 检查查询语句是否正确使用小写 Tag 名称（job、project、file）

### Q3: VID 长度超限错误

**错误信息**：`Storage Error: E_INVALID_VERTEX_ID: The length of vertex id exceeds the limit`

**原因**：作业名称作为 VID 使用，超过了 NebulaGraph 的最大长度限制（当前配置为 255 字符）

**解决**：
- 确保作业名称不超过 255 字符
- 参考当前生成的格式：`job_{工程后缀}_{作业类型}_{业务域}_{序号}`
- 避免使用过长的业务域标识
- 当前生成的作业名称通常在 20-30 字符之间，远低于限制
- 如需支持更长的 VID，可使用 `scripts/recreate_space.py` 重新创建空间（NebulaGraph 最大支持 FIXED_STRING(255)）

### Q4: 无法连接到 NebulaGraph

**错误信息**：`无法连接到 NebulaGraph: <host>` / `请确保 NebulaGraph 服务已启动并运行在指定端口`

**原因**：`nebula.yaml` 中 `host/port` 指向的外部 graphd 地址不可达，或外部集群未启动。

**解决**：
- 检查项目根目录 `nebula.yaml` 中 `host` 是否为外部 graphd 可达的地址（容器访问需用宿主机 IP 或域名，不能用 localhost）
- 确认外部 NebulaGraph 集群已启动、端口可连通
- 也可用环境变量 `NEBULA_HOST` / `NEBULA_PORT` / `NEBULA_USER` / `NEBULA_PASSWORD` / `NEBULA_SPACE` 临时覆盖
- 连接正常后直接运行脚本即可，无需额外参数：

```bash
python scripts/recreate_space.py
```

### Q5: 导入速度慢

**原因**: 单次导入数据量较大

**解决**: 当前脚本已优化，使用标准 csv 库替代 pandas，性能已提升

---

## 数据模型

### 标签（Tags）

#### job（作业标签）

| 属性 | 类型 | 说明 |
|------|------|------|
| job_name | string | 作业名称 |
| project_name | string | 所属工程 |
| script_name | string | 脚本名称 |
| status | string | 运行状态 |
| t_minus_3_status | string | T-3状态 |
| t_minus_2_status | string | T-2状态 |
| t_minus_1_status | string | T-1状态 |
| t_status | string | T状态 |
| auto_start_time | string | 自启动时间 |
| latest_start_time | string | 最晚开始时间 |
| latest_end_time | string | 最晚结束时间 |

#### project（工程标签）

| 属性 | 类型 | 说明 |
|------|------|------|
| project_name | string | 工程名称 |
| application_system | string | 应用系统 |
| created_at | timestamp | 创建时间 |

#### file（文件标签）

| 属性 | 类型 | 说明 |
|------|------|------|
| file_path | string | 文件路径 |
| file_type | string | 文件类型 |
| size | int | 文件大小 |
| last_modified | timestamp | 最后修改时间 |

### 边类型（Edges）

#### BELONGS_TO（作业属于工程）

| 属性 | 类型 | 说明 |
|------|------|------|
| created_at | timestamp | 创建时间 |

- 起点：作业节点（job）
- 终点：工程节点（project）

#### DEPENDS_ON_JOB（作业依赖作业）

| 属性 | 类型 | 说明 |
|------|------|------|
| dependency_type | string | 依赖类型（INTERNAL/EXTERNAL） |
| upstream_file_name | string | 上游文件名 |
| received_file_name | string | 接收文件名 |
| created_at | timestamp | 创建时间 |

- 起点：上游作业
- 终点：下游作业

