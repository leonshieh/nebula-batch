
"""
FastAPI 路由定义
"""

from fastapi import APIRouter, HTTPException
from src.models.schemas import (
    ProjectStatusRequest, ProjectStatusResponse,
    JobTraceRequest, JobTraceResponse, ErrorResponse
)
from src.services.enhanced_path_query import EnhancedPathQuery

router = APIRouter()

# 初始化查询服务
path_query = EnhancedPathQuery()


@router.post(
    "/api/projects/status",
    response_model=ProjectStatusResponse,
    responses={
        200: {"description": "成功查询工程状态"},
        500: {"model": ErrorResponse, "description": "服务器内部错误"}
    },
    summary="查询工程运行状态",
    description="输入工程名（可选），查询所有工程或指定工程的运行状态"
)
async def get_project_status(request: ProjectStatusRequest):
    """
    查询工程运行状态
    
    Args:
        request: 包含工程名的请求体
        
    Returns:
        工程状态响应
    """
    try:
        projects = path_query.get_project_status(request.project_name)
        return ProjectStatusResponse(projects=projects)
    except Exception as e:
        raise HTTPException(
            status_code=500,
            detail=ErrorResponse(error=str(e), detail="查询工程状态时出错")
        )


@router.post(
    "/api/jobs/trace",
    response_model=JobTraceResponse,
    responses={
        200: {"description": "成功溯源作业链路"},
        404: {"model": ErrorResponse, "description": "作业不存在"},
        500: {"model": ErrorResponse, "description": "服务器内部错误"}
    },
    summary="作业链路溯源",
    description="输入作业名和工程名，溯源该作业的上下游链路（默认最大10跳）"
)
async def trace_job(request: JobTraceRequest):
    """
    溯源作业的上下游链路
    
    Args:
        request: 包含作业名、工程名、上下游最大深度的请求体
        
    Returns:
        作业链路溯源响应
    """
    try:
        result = path_query.trace_job_paths(
            job_name=request.job_name,
            project_name=request.project_name,
            upstream_max_depth=request.upstream_max_depth,
            downstream_max_depth=request.downstream_max_depth
        )
        
        if 'error' in result:
            raise HTTPException(
                status_code=404,
                detail=ErrorResponse(error=result['error'], detail="作业链路溯源失败")
            )
        
        return JobTraceResponse(
            target_job=result['target_job'],
            upstream_paths=result['upstream_paths'],
            downstream_paths=result['downstream_paths']
        )
    except HTTPException:
        raise
    except Exception as e:
        raise HTTPException(
            status_code=500,
            detail=ErrorResponse(error=str(e), detail="溯源作业链路时出错")
        )


@router.get("/health")
async def health_check():
    """
    健康检查接口
    
    Returns:
        服务状态
    """
    return {
        "status": "healthy",
        "service": "nebula-batch-job-api"
    }

