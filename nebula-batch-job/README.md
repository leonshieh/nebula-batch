# 批量作业导入 NebulaGraph 工程

## 项目简介

本工程用于将批量作业数据导入到 NebulaGraph 数据库中，支持作业属性管理、依赖关系管理和状态跟踪。

## 项目结构

```
ebula-batch-job/
├── config/          # 配置文件
│   └── config.yaml  # NebulaGraph 连接配置
├── data/            # 数据文件
│   ├── jobs.csv              # 作业数据
│   ├── projects.csv          # 工程数据
│   ├── files.csv             # 文件数据
│   ├── job_dependencies.csv  # 作业依赖关系
│   └── file_dependencies.csv # 文件依赖关系
├── scripts/         # 脚本文件
│   └── import_batch_jobs.py  # 主导入脚本
├── src/             # 源代码
│   ├── data_cleaner.py       # 数据清洗模块
│   └── nebula_importer.py    # NebulaGraph 导入模块
├── requirements.txt # Python 依赖
└── README.md        # 项目文档
```

## 数据模型

### 节点类型

1. **Job (作业)**
   - 属性: job_name, project_name, description, script_name, status, last_run_time, created_at

2. **Project (工程)**
   - 属性: project_name, description, created_at

3. **File (文件)**
   - 属性: file_path, file_type, size, last_modified

### 关系类型

1. **BELONGS_TO (属于)** - Job → Project
2. **DEPENDS_ON_JOB (依赖作业)** - Job → Job
3. **DEPENDS_ON_FILE (依赖文件)** - Job → File

## 环境要求

- Python 3.7+
- NebulaGraph 3.0+
- 依赖包: nebula3-python, pandas, python-dateutil, pyyaml

## 安装依赖

```bash
pip install -r requirements.txt
```

## 配置修改

编辑 `config/config.yaml` 文件，设置 NebulaGraph 连接信息：

```yaml
nebula:
  host: localhost
  port: 9669
  username: root
  password: nebula
  space: batch_job_space
```

## 数据准备

在 `data/` 目录下准备以下 CSV 文件：

1. **jobs.csv**: 作业数据
   - 字段: job_name, project_name, description, script_name, status, last_run_time

2. **projects.csv**: 工程数据
   - 字段: project_name, description

3. **files.csv**: 文件数据
   - 字段: file_path, file_type, size, last_modified

4. **job_dependencies.csv**: 作业依赖关系
   - 字段: source_job, target_job, dependency_type

5. **file_dependencies.csv**: 文件依赖关系
   - 字段: job_name, file_path, file_type

## 运行导入

```bash
python scripts/import_batch_jobs.py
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

## 注意事项

1. 确保 NebulaGraph 服务已经启动
2. 确保网络连接正常
3. 数据文件编码为 UTF-8
4. 首次运行会自动创建数据库模式