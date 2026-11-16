#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
删除数据库模式
"""

import sys
import os

# 添加项目根目录到Python路径
sys.path.append(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from src.controllers.batch_job_controller import BatchJobController

if __name__ == "__main__":
    # 项目根目录
    project_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    config_path = f"{project_root}\config\config.yaml"
    
    print("开始删除数据库模式...")
    
    controller = BatchJobController(config_path)
    success = controller.drop_schema()
    
    if success:
        print("数据库模式删除成功！")
    else:
        print("数据库模式删除失败！")
