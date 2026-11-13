
# NebulaGraph连接服务

from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config
import os
import yaml

class NebulaConnection:
    def __init__(self, config_path):
        with open(config_path, 'r', encoding='utf-8') as f:
            self.config = yaml.safe_load(f)
        
        # 初始化连接池
        nebula_config = Config()
        nebula_config.max_connection_pool_size = 10
        
        # 允许用环境变量覆盖，方便容器部署时不用改配置文件
        self.host = os.environ.get('NEBULA_HOST', self.config['nebula']['host'])
        self.port = int(os.environ.get('NEBULA_PORT', self.config['nebula']['port']))
        self.username = os.environ.get('NEBULA_USER', self.config['nebula']['username'])
        self.password = os.environ.get('NEBULA_PASSWORD', self.config['nebula']['password'])
        self.space = os.environ.get('NEBULA_SPACE', self.config['nebula']['space'])
        
        self.connection_pool = ConnectionPool()
        try:
            self.connection_pool.init([(self.host, self.port)], nebula_config)
            print(f"成功连接到 NebulaGraph: {self.host}:{self.port}")
        except Exception as e:
            print(f"警告: 无法连接到 NebulaGraph: {e}")
            print("请确保 NebulaGraph 服务已启动并运行在指定端口")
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
