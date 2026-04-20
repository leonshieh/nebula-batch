"""
Nebula 批量作业调度系统 API 入口
基于 FastAPI 框架
"""

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from fastapi.openapi.docs import get_swagger_ui_html
import os
from src.controllers.api_routes import router

# 检测是否为离线环境
OFFLINE_MODE = 'true'
# 创建 FastAPI 应用
app = FastAPI(
    title="Nebula 批量作业调度系统 API",
    description="用于查询工程状态和作业链路溯源的 REST API",
    version="1.0.0",
    docs_url=None,
    redoc_url=None,
)

# 配置静态文件服务（如果存在 static 目录）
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

@app.get("/docs", include_in_schema=False)
async def custom_swagger_ui_html():
    return get_swagger_ui_html(
        openapi_url=app.openapi_url,
        title="Nebula Batch Job API",
        swagger_js_url="/static/swagger-ui-bundle.js",
        swagger_css_url="/static/swagger-ui.css",
        swagger_favicon_url="/static/favicon.png"
    )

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
