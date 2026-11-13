package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 单个处置方案的统计（相同文案合并） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SolutionStat {

    private String solution;

    private int count;

    private String sampleJob;

    private String errorType;

    private String lastErrorTime;
}
