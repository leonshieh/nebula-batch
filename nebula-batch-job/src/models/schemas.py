
"""
API 数据模型定义 - 使用 Pydantic 2.x
"""

from pydantic import BaseModel, Field
from typing import List, Optional, Dict, Any


class JobInfo(BaseModel):
    """作业信息"""
    job_name: str = Field(description="作业名称")
    project_name: str = Field(description="所属工程名称")
    script_name: str = Field(description="脚本名称")
    status: str = Field(description="作业状态")
    auto_start_time: Optional[str] = Field(default=None, description="自启动时间")
    latest_start_time: Optional[str] = Field(default=None, description="最晚开始时间")
    latest_end_time: Optional[str] = Field(default=None, description="最晚结束时间")
    t_minus_3_status: Optional[str] = Field(default=None)
    t_minus_2_status: Optional[str] = Field(default=None)
    t_minus_1_status: Optional[str] = Field(default=None)
    t_status: Optional[str] = Field(default=None)


class ProjectInfo(BaseModel):
    """工程信息"""
    project_name: str = Field(description="工程名称")
    application_system: str = Field(description="应用系统")


class NodeInfo(BaseModel):
    """节点信息"""
    id: str = Field(description="节点ID")
    type: str = Field(description="节点类型: Job, Project, File")
    properties: Dict[str, Any] = Field(description="节点属性")


class EdgeInfo(BaseModel):
    """边信息"""
    type: str = Field(description="边类型: BELONGS_TO, DEPENDS_ON_JOB")
    source: str = Field(description="源节点ID")
    target: str = Field(description="目标节点ID")
    properties: Dict[str, Any] = Field(description="边属性")


class PathLink(BaseModel):
    """链路信息"""
    nodes: List[NodeInfo] = Field(description="链路中的节点列表，按拓扑顺序排列")
    edges: List[EdgeInfo] = Field(description="链路中的边列表")
    direction: str = Field(description="链路方向: upstream, downstream, bidirectional")


class ProjectStatusRequest(BaseModel):
    """工程状态查询请求"""
    project_name: Optional[str] = Field(default=None, description="工程名称（可选，不填则查询所有工程）")


class ProjectStatusResponse(BaseModel):
    """工程状态查询响应"""
    projects: List[Dict[str, Any]] = Field(description="工程列表及其状态信息")


class JobTraceRequest(BaseModel):
    """作业链路溯源请求"""
    job_name: str = Field(description="作业名称")
    project_name: str = Field(description="所属工程名称")
    upstream_max_depth: int = Field(default=10, ge=1, le=20, description="向上溯源最大链路长度（跳数）")
    downstream_max_depth: int = Field(default=10, ge=1, le=20, description="向下溯源最大链路长度（跳数）")


class JobTraceResponse(BaseModel):
    """作业链路溯源响应"""
    target_job: JobInfo = Field(description="目标作业信息")
    upstream_paths: List[PathLink] = Field(description="上游链路列表")
    downstream_paths: List[PathLink] = Field(description="下游链路列表")


class ErrorResponse(BaseModel):
    """错误响应"""
    error: str = Field(description="错误信息")
    detail: Optional[str] = Field(default=None, description="详细信息")

