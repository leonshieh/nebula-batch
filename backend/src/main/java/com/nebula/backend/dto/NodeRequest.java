package com.nebula.backend.dto;

import lombok.Data;

import java.util.Map;

/**
 * 链路节点维护请求
 */
@Data
public class NodeRequest {
    /** 节点类型：job / project / file */
    private String type;
    /** 节点标识（VID）：job_name / project_name / file_name */
    private String vid;
    /** 节点属性（键值对，键为属性名） */
    private Map<String, String> properties;
}
