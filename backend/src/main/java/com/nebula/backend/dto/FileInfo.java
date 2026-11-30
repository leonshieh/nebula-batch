package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileInfo {

    private String fileName;
    /** 文件中文名称（数据源里可选的 file_name_cn） */
    private String fileNameCn;
    private String fileType;
    private String fileCategory;
    private String description;
    private String projectName;
    private List<String> jobNames;
}
