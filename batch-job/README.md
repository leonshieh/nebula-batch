# Nebula 批量作业数据导入工具

## 项目简介

本工具用于将批量作业数据导入到 NebulaGraph 数据库中，支持作业属性管理、依赖关系管理和状态跟踪。

**注意**: 后台 API 服务已迁移至 `nebula-backend` 项目，本项目仅用于数据导入和管理。

## 项目结构

```
nebula-batch-job/
├── config/              # 配置文件
│   └── config.yaml      # 导入设置（连接配置见项目根 nebula.yaml）
├── data/                # 数据文件目录
├── offline_packages/    # 离线依赖包
├── scripts/             # 脚本文件
│   ├── check_space_config.py    # 检查空间配置
│   ├── clear_data.py            # 清理数据
│   ├── drop_schema.py           # 删除 Schema
│   ├── generate_mock_data.py    # 生成测试数据
│   ├── import_mock_data.py      # 导入测试数据
│   ├── recreate_schema.py       # 重建 Schema
│   └── recreate_space.py        # 重建图空间
├── src/                 # 源代码
│   ├── models/          # 数据模型
│   ├── services/        # 服务模块
│   │   ├── data_cleaner.py      # 数据清洗
│   │   ├── data_importer.py     # 数据导入
│   │   ├── schema_manager.py    # Schema 管理
│   │   ├── nebula_connection.py # NebulaGraph 连接
│   │   └── validator.py         # 数据验证
│   └── utils/           # 工具函数
├── requirements.txt     # Python 依赖
└── README.md            # 项目文档
```

## 数据模型

### 节点类型

1. **Job (作业)**
   - 属性: job_name, project_name, description, script_name, status, last_run_time, created_at

2. **Project (工程)**
   - 属性: project_name, application_system, created_at

3. **File (文件)**
   - 属性: file_path, file_type, size, last_modified

### 关系类型

1. **BELONGS_TO (属于)** - Job → Project
2. **DEPENDS_ON_JOB (依赖作业)** - Job → Job
3. **INPUT_FILE (输入文件)** - Job → File
4. **OUTPUT_FILE (输出文件)** - Job → File

## 环境要求

- Python 3.10+
- NebulaGraph 3.0+
- 依赖包: nebula3-python, pandas, python-dateutil, pyyaml

## 安装依赖

### 在线安装
```bash
pip install -r requirements.txt
```

### 离线安装
```bash
pip install --no-index --find-links=./offline_packages -r requirements.txt
```

## 配置修改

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

## 快速开始

> 脚本自动从 `nebula.yaml` 读取连接配置，无需额外参数。

### 1. 创建图空间
```bash
python scripts/recreate_space.py
```

### 2. 创建 Schema
```bash
python scripts/recreate_schema.py
```

### 3. 生成测试数据（可选）
```bash
python scripts/generate_mock_data.py
```

### 4. 导入数据
```bash
python scripts/import_mock_data.py
```

### 5. 验证数据
```bash
python scripts/check_space_config.py
```

## 数据清洗规则

1. **状态转换**: 将中文状态转换为英文枚举值
   - 未运行 → NOT_RUNNING
   - 运行中 → RUNNING
   - 已完成 → COMPLETED
   - 异常 → FAILED

2. **文件类型转换**:
   - 数据文件 → DATA
   - 标识文件 → FLAG

3. **依赖类型转换**:
   - 本工程 → INTERNAL
   - 外部工程 → EXTERNAL

4. **时间格式**: 统一转换为时间戳

5. **空值处理**: 对空字段设置默认值

## 常用脚本说明

| 脚本 | 功能 |
|------|------|
| `recreate_space.py` | 创建或重建图空间 |
| `recreate_schema.py` | 创建或重建 Schema |
| `import_mock_data.py` | 导入测试数据 |
| `generate_mock_data.py` | 生成测试数据 |
| `clear_data.py` | 清理所有数据 |
| `drop_schema.py` | 删除 Schema |
| `check_space_config.py` | 检查空间配置 |

## 注意事项

1. 确保 NebulaGraph 服务已经启动（外部集群）
2. 确保网络连接正常：连接信息在项目根目录 `nebula.yaml`，脚本自动读取；`host` 需填外部 graphd 可达的地址
3. 数据文件编码为 UTF-8
4. 首次运行会自动创建数据库模式
5. 后台 API 服务请使用 `nebula-backend` 项目

## 相关项目

- **nebula-backend**: Spring Boot 后台服务，提供 REST API
- **nebula-frontend**: React 前端界面，提供可视化展示
