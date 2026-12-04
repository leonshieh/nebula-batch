package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobInfo {

    private String jobName;
    /** 作业中文名称（数据源里可选的 job_name_cn，没有则为 null/空） */
    private String jobNameCn;
    private String projectName;
    private String scriptName;
    /** 主作业名（调度表可选列） */
    private String mainJobName;
    /** 是否首节点（调度表可选列，原样保存「是/否」） */
    private String isFirstNode;
    /** 告警联系人（调度表可选列） */
    private String alertContact;
    /** 报表日期（调度表可选列） */
    private String reportDate;
}
