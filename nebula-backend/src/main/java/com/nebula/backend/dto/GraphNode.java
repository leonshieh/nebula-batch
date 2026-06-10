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
public class GraphNode {
    private String id;
    private String type;
    private String label;
    private JobInfo properties;
    private FileInfo fileProperties;
    private List<String> outputFiles;
    private List<String> inputFiles;
}
