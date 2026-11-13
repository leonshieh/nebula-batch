package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 报错类型下涉及的作业引用（用于前端点击跳转链路） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ErrorJobRef {

    private String jobName;

    private String projectName;

    /** 该作业在此类型下最近一次报错时间 */
    private String lastErrorTime;
}
