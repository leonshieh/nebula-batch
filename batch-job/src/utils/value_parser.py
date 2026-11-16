
"""
ValueParser 工具类
用于统一解析 NebulaGraph 返回的 Value 对象
"""

class ValueParser:
    @staticmethod
    def parse_string(value, default="未知"):
        """
        解析字符串类型的 Value 对象
        
        Args:
            value: NebulaGraph 返回的 Value 对象
            default: 默认值
            
        Returns:
            str: 解析后的字符串
        """
        try:
            # 先尝试获取字符串值
            if hasattr(value, 'get_sVal'):
                s_val = value.get_sVal()
                if s_val:
                    return s_val.decode('utf-8')
                return ""
            
            # 尝试获取整数值
            if hasattr(value, 'get_iVal'):
                i_val = value.get_iVal()
                if i_val is not None:
                    return str(i_val)
            
            # 尝试获取浮点值
            if hasattr(value, 'get_fVal'):
                f_val = value.get_fVal()
                if f_val is not None:
                    return str(f_val)
            
            # 尝试获取布尔值
            if hasattr(value, 'get_bVal'):
                b_val = value.get_bVal()
                if b_val is not None:
                    return str(b_val)
            
            return str(value)
        except:
            return str(value)
    
    @staticmethod
    def parse_row_values(row, field_names, defaults=None):
        """
        解析一行数据的多个字段
        
        Args:
            row: NebulaGraph 返回的行对象
            field_names: 字段名列表
            defaults: 默认值列表（可选）
            
        Returns:
            dict: 解析后的字段字典
        """
        if defaults is None:
            defaults = ["未知"] * len(field_names)
        
        result = {}
        
        if hasattr(row, 'values'):
            for i, field_name in enumerate(field_names):
                if i < len(row.values):
                    result[field_name] = ValueParser.parse_string(row.values[i], defaults[i])
                else:
                    result[field_name] = defaults[i]
        else:
            for i, field_name in enumerate(field_names):
                result[field_name] = defaults[i]
        
        return result

