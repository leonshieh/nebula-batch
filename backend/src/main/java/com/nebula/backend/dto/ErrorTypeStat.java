package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 单个报错类型的统计 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ErrorTypeStat {

    private String errorType;

    private int count;

    /** 占该子系统记录数的比例，0~1，保留 3 位小数 */
    private double ratio;

    /** 代表性作业 */
    private String sampleJob;

    /** 该类型最近一次的处理方式 */
    private String sampleSolution;

    /** 该类型最近一次报错时间 */
    private String lastErrorTime;

    /** 该类型涉及的全部作业（去重、按最近报错时间倒序），供前端跳转链路 */
    private List<ErrorJobRef> jobs;
}
