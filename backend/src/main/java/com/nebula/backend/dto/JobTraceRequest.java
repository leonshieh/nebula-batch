package com.nebula.backend.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class JobTraceRequest {

    @NotBlank(message = "作业名称不能为空")
    private String jobName;

    @NotBlank(message = "子系统名称不能为空")
    private String projectName;

    @Min(value = 1, message = "上游链路最大长度不能小于1")
    @Max(value = 20, message = "上游链路最大长度不能大于20")
    private int upstreamMaxLength = 10;

    @Min(value = 1, message = "下游链路最大长度不能小于1")
    @Max(value = 20, message = "下游链路最大长度不能大于20")
    private int downstreamMaxLength = 10;
}
