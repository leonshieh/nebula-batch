package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 异常统计总览（按子系统维度的报错类型 Top N + 处置方案 Top N + 时间趋势） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ErrorStatsResponse {

    /** 统计时间，前端展示用 */
    private String generatedAt;

    /** 请求的 Top N */
    private int topN;

    /** 全部处置记录数 */
    private int totalRecords;

    /** 涉及的作业数 */
    private int totalJobs;

    /** 覆盖的子系统数 */
    private int totalSubsystems;

    private List<SubsystemErrorStat> subsystems;

    /** 按周的趋势（最多 26 周） */
    private List<TrendBucket> weekTrend;

    /** 按月的趋势（最多 12 个月） */
    private List<TrendBucket> monthTrend;
}
