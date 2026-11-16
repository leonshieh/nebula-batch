package com.nebula.backend.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SubsystemTopologyRequest {

    @NotBlank(message = "子系统名称不能为空")
    private String projectName;
}
