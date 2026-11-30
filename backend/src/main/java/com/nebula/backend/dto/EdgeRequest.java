package com.nebula.backend.dto;

import lombok.Data;

import java.util.Map;

/**
 * 链路路径（关系边）维护请求
 */
@Data
public class EdgeRequest {
    /** 边类型：BELONGS_TO / DEPENDS_ON_JOB / INPUT_FILE / OUTPUT_FILE */
    private String type;
    /** 源节点标识 */
    private String source;
    /** 目标节点标识 */
    private String target;
    /** 边属性（键值对） */
    private Map<String, String> properties;
}
