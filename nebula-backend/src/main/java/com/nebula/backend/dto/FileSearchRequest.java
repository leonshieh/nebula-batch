package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileSearchRequest {

    private String fileName;

    private String projectName;

    private String fileCategory;

    private int page = 1;

    private int pageSize = 20;

    private String sortBy = "fileName";

    private String sortOrder = "asc";

    public int getOffset() {
        return (page - 1) * pageSize;
    }
}
