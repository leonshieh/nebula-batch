package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobTraceResponse {

    private JobInfo targetJob;
    private int upstreamPathCount;
    private List<List<JobInfo>> upstreamPaths;
    private int downstreamPathCount;
    private List<List<JobInfo>> downstreamPaths;

    /**
     * 链路中所有作业的历史异常处理记录（按作业名从统一数据源 job_error 读取：Nebula + sqlite）。
     * 只包含有记录的作业，按报错时间倒序。
     */
    private List<JobErrorRecord> errorSolutions;

    /** 链路中出现且带异常处理方案的作业数（方便前端直接展示） */
    private int errorJobCount;
}
