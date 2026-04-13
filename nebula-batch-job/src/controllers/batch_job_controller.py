# 批量作业控制器

from src.services.schema_manager import SchemaManager
from src.services.data_importer import DataImporter
from src.services.validator import Validator
from src.services.path_query import PathQuery

class BatchJobController:
    def __init__(self, config_path):
        self.config_path = config_path
    
    def init_schema(self):
        """
        初始化数据库模式
        """
        schema_manager = SchemaManager(self.config_path)
        return schema_manager.create_schema()
    
    def drop_schema(self):
        """
        删除数据库模式
        """
        schema_manager = SchemaManager(self.config_path)
        return schema_manager.drop_schema()
    
    def import_data(self):
        """
        导入数据
        """
        importer = DataImporter(self.config_path)
        importer.import_all()
    
    def validate_data(self):
        """
        验证数据
        """
        validator = Validator(self.config_path)
        validator.validate()
    
    def query_paths(self, node_id, max_depth=3):
        """
        查询节点链路
        :param node_id: 节点ID
        :param max_depth: 最大深度
        :return: 链路信息
        """
        query = PathQuery(self.config_path)
        return query.get_node_paths(node_id, max_depth)
