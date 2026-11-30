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
}
