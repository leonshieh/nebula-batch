# NebulaGraph 连接配置读取
# 连接配置统一从项目根目录的 nebula.yaml 读取，不再依赖 config/config.yaml。

import os
import yaml

# nebula.yaml 的候选路径：兼容容器内挂载与本机直跑两种场景
#   容器内：/app/src/services -> /app/nebula.yaml（向上两级）
#   本机直跑：batch-job/src/services -> 项目根 nebula.yaml（向上三级）


def resolve_nebula_config(filename='nebula.yaml'):
    """定位 nebula.yaml 文件路径，返回第一个存在的候选路径。"""
    here = os.path.dirname(os.path.abspath(__file__))
    candidates = [
        os.path.join(here, filename),
        os.path.join(here, '..', filename),
        os.path.join(here, '..', '..', filename),
        os.path.join(here, '..', '..', '..', filename),
        filename,  # 当前工作目录相对路径
    ]
    for path in candidates:
        if os.path.isfile(path):
            return path
    return filename  # 都不存在时返回默认名，让后续报错清晰


def load_nebula_config():
    """从 nebula.yaml 读取 NebulaGraph 连接配置。

    返回 dict：host / port / username / password / space。
    环境变量仍可覆盖（便于临时调试），但默认值以 nebula.yaml 为准。
    """
    path = resolve_nebula_config()
    with open(path, 'r', encoding='utf-8') as f:
        cfg = yaml.safe_load(f) or {}
    nebula = cfg.get('nebula', {}) or {}

    return {
        'host': os.environ.get('NEBULA_HOST', nebula.get('host', 'localhost')),
        'port': int(os.environ.get('NEBULA_PORT', nebula.get('port', 9669))),
        'username': os.environ.get('NEBULA_USER', nebula.get('username', 'root')),
        'password': os.environ.get('NEBULA_PASSWORD', nebula.get('password', 'nebula')),
        'space': os.environ.get('NEBULA_SPACE', nebula.get('space', 'batch_job_space')),
    }
