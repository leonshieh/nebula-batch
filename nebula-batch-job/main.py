

"""
Nebula 批量作业调度系统 API 入口
基于 FastAPI 框架
"""

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
import os
from src.controllers.api_routes import router

# 检测是否为离线环境
OFFLINE_MODE = os.getenv('OFFLINE_MODE', 'false').lower() == 'true'

# 创建 FastAPI 应用
app = FastAPI(
    title="Nebula 批量作业调度系统 API",
    description="用于查询工程状态和作业链路溯源的 REST API",
    version="1.0.0",
    # Swagger UI 配置
    swagger_ui_parameters=OFFLINE_MODE and {
        "defaultModelsExpandDepth": -1,
        "syntaxHighlight.theme": "monokai"
    } or None,
    docs_url="/docs",
    redoc_url="/redoc",
    # 离线模式下的静态资源路径
    swagger_js_url=OFFLINE_MODE and "/static/swagger-ui-bundle.js" or None,
    swagger_css_url=OFFLINE_MODE and "/static/swagger-ui.css" or None,
    swagger_favicon_url=OFFLINE_MODE and "/static/favicon.png" or None,
    redoc_js_url=OFFLINE_MODE and "/static/redoc.standalone.js" or None,
    redoc_favicon_url=OFFLINE_MODE and "/static/favicon.png" or None
)

# 配置静态文件服务（如果存在 static 目录）
if os.path.exists('static'):
    app.mount("/static", StaticFiles(directory="static"), name="static")

# 配置 CORS
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# 注册路由
app.include_router(router)

# 根路径
@app.get("/")
async def root():
    """
    根路径 - API 说明
    
    Returns:
        API 说明信息
    """
    return {
        "message": "Nebula 批量作业调度系统 API",
        "version": "1.0.0",
        "mode": "offline" if OFFLINE_MODE else "online",
        "docs": "/docs",
        "redoc": "/redoc",
        "health": "/health"
    }

# 健康检查
@app.get("/health")
async def health_check():
    """
    健康检查接口
    
    Returns:
        健康状态
    """
    return {
        "status": "healthy",
        "service": "nebula-batch-job-api"
    }

if __name__ == "__main__":
    import uvicorn
    uvicorn.run(
        "main:app",
        host="0.0.0.0",
        port=8000,
        reload=True
    )

