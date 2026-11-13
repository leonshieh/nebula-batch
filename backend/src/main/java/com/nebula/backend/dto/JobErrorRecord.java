package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批量作业异常处理记录（对应图库标签 job_error）。
 *
 * 表结构：作业名 | 报错时间 | 报错类型 | 处理方式
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobErrorRecord {

    private String jobName;

    /** 所属子系统（由 job 标签回填，统计用；可能为空） */
    private String projectName;

    /** 报错时间，格式 yyyy-MM-dd HH:mm:ss */
    private String errorTime;

    /** 报错类型，如「上游文件未到达」「脚本执行失败」 */
    private String errorType;

    /** 处理方式（人工处置经验） */
    private String solution;
}
