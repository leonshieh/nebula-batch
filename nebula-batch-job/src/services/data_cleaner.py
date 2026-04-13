# 数据清洗服务

import pandas as pd
from src.models.base import STATUS_MAP, DEPENDENCY_TYPE_MAP, FILE_TYPE_MAP

class DataCleaner:
    @staticmethod
    def clean_jobs_data(df):
        """
        清洗作业数据
        :param df: 作业数据DataFrame
        :return: 清洗后的作业数据
        """
        # 处理空值
        df = df.fillna({"status": "未知"})
        
        # 转换状态
        df["status"] = df["status"].apply(lambda x: STATUS_MAP.get(x, "UNKNOWN"))
        
        # 转换时间字段
        time_fields = ["auto_start_time", "latest_start_time", "latest_end_time"]
        for field in time_fields:
            if field in df.columns:
                # 确保字段为字符串类型
                df[field] = df[field].astype(str)
                # 处理空值和无效值
                df[field] = df[field].apply(lambda x: 0 if pd.isna(x) or x in ['nan', 'NaT'] else x)
        
        return df
    
    @staticmethod
    def clean_projects_data(df):
        """
        清洗工程数据
        :param df: 工程数据DataFrame
        :return: 清洗后的工程数据
        """
        # 处理空值
        df = df.fillna({})
        
        return df
    
    @staticmethod
    def clean_files_data(df):
        """
        清洗文件数据
        :param df: 文件数据DataFrame
        :return: 清洗后的文件数据
        """
        # 处理空值
        df = df.fillna({"file_type": "DATA"})
        
        # 转换文件类型
        df["file_type"] = df["file_type"].apply(lambda x: FILE_TYPE_MAP.get(x, "DATA"))
        
        return df
    
    @staticmethod
    def clean_job_dependencies_data(df):
        """
        清洗作业依赖关系数据
        :param df: 作业依赖关系数据DataFrame
        :return: 清洗后的作业依赖关系数据
        """
        # 处理空值
        df = df.fillna({"dependency_type": "本工程"})
        
        # 转换依赖类型
        df["dependency_type"] = df["dependency_type"].apply(lambda x: DEPENDENCY_TYPE_MAP.get(x, "INTERNAL"))
        
        return df
