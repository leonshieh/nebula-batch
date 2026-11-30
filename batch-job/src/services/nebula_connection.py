# NebulaGraph连接服务

from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config
import os

from src.services.nebula_config import load_nebula_config


class NebulaConnection:
    def __init__(self, config_path=None):
        # 连接配置统一从 nebula.yaml 读取（config_path 保留兼容，不再作为连接来源）
        cfg = load_nebula_config()
        self.host = cfg['host']
        self.port = cfg['port']
        self.username = cfg['username']
        self.password = cfg['password']
        self.space = cfg['space']

        # 初始化连接池
        nebula_config = Config()
        nebula_config.max_connection_pool_size = 10

        self.connection_pool = ConnectionPool()
        try:
            self.connection_pool.init([(self.host, self.port)], nebula_config)
            print(f"成功连接到 NebulaGraph: {self.host}:{self.port}")
        except Exception as e:
            print(f"警告: 无法连接到 NebulaGraph: {e}")
            print("请检查 nebula.yaml 中的连接配置与外部 NebulaGraph 集群状态")
            self.connection_pool = None

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc_val, exc_tb):
        self.close()

    def get_session(self):
        """
        获取会话
        :return: 会话对象
        """
        if not self.connection_pool:
            return None
        return self.connection_pool.session_context(self.username, self.password)

    def use_space(self, session):
        """
        使用空间
        :param session: 会话对象
        :return: 是否成功
        """
        if not session:
            return False
        result = session.execute(f'USE {self.space}')
        return result.is_succeeded()

    def close(self):
        """
        关闭连接池
        """
        if self.connection_pool:
            self.connection_pool.close()
