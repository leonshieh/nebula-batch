
"""
NodeValidator 基类
抽象节点验证的通用逻辑
"""

from src.utils.value_parser import ValueParser

class NodeValidator:
    def __init__(self, session, tag_name, fetch_fields, display_fields, display_title):
        """
        初始化节点验证器
        
        Args:
            session: NebulaGraph 会话对象
            tag_name: 节点标签名
            fetch_fields: FETCH 语句中要获取的字段列表
            display_fields: 显示时的字段名列表（与 fetch_fields 对应）
            display_title: 显示时的标题
        """
        self.session = session
        self.tag_name = tag_name
        self.fetch_fields = fetch_fields
        self.display_fields = display_fields
        self.display_title = display_title
    
    def get_node_ids(self):
        """
        获取所有该标签节点的 ID
        
        Returns:
            list: 节点 ID 列表
        """
        query = f'MATCH (n:{self.tag_name}) RETURN id(n)'
        result = self.session.execute(query)
        
        node_ids = []
        if result.is_succeeded():
            for row in result.rows():
                if hasattr(row, 'values') and len(row.values) > 0:
                    node_id = ValueParser.parse_string(row.values[0], "")
                    if node_id:
                        node_ids.append(node_id)
        
        return node_ids
    
    def fetch_node_properties(self, node_id):
        """
        获取单个节点的属性
        
        Args:
            node_id: 节点 ID
            
        Returns:
            dict: 节点属性字典
        """
        yield_fields = ', '.join([f'{self.tag_name}.{field}' for field in self.fetch_fields])
        query = f'FETCH PROP ON {self.tag_name} "{node_id}" YIELD {yield_fields}'
        result = self.session.execute(query)
        
        if result.is_succeeded() and len(result.rows()) > 0:
            row = result.rows()[0]
            defaults = ["未知"] * len(self.display_fields)
            return ValueParser.parse_row_values(row, self.display_fields, defaults)
        
        # 返回默认值
        return {field: "未知" for field in self.display_fields}
    
    def validate(self, limit=None):
        """
        验证节点
        
        Args:
            limit: 显示节点数量限制（None 表示显示所有）
        """
        node_ids = self.get_node_ids()
        count = len(node_ids)
        
        print(f"\n{self.display_title}数量: {count}")
        
        if count == 0:
            return
        
        display_ids = node_ids[:limit] if limit else node_ids
        print(f"{self.display_title}:")
        
        for i, node_id in enumerate(display_ids):
            try:
                props = self.fetch_node_properties(node_id)
                self._display_node(i + 1, props)
            except Exception as e:
                print(f"  {i+1}. 节点获取失败, 错误: {e}")
    
    def _display_node(self, index, props):
        """
        显示单个节点（子类可以重写此方法来自定义显示格式）
        
        Args:
            index: 节点索引
            props: 节点属性字典
        """
        # 默认实现：显示所有属性
        prop_str = ', '.join([f'{key}: {value}' for key, value in props.items()])
        print(f"  {index}. {prop_str}")

