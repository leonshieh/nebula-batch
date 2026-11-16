package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 按子系统聚合的异常统计 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubsystemErrorStat {

    private String subsystem;

    /** 该子系统的处置记录总数 */
    private int totalRecords;

    /** 涉及的不同作业数 */
    private int affectedJobs;

    /** 高频报错类型（count 倒序，截断到 topN） */
    private List<ErrorTypeStat> topErrorTypes;

    /** 高频处置方案（相同文案合并计数，截断到 topN） */
    private List<SolutionStat> topSolutions;
}
