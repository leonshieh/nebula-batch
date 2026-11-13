package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/** 时间趋势的一个桶（一周或一月） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TrendBucket {

    /** 机器可读的键：周为 2026-W45，月为 2026-11 */
    private String key;

    /** 展示用标签：W45 / 2026-11 */
    private String label;

    /** 该桶内报错记录总数 */
    private int count;

    /** 按子系统拆分，用于堆叠柱状图 */
    private Map<String, Integer> bySubsystem;
}
