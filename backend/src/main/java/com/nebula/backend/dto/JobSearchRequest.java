package com.nebula.backend.dto;

import lombok.Data;

@Data
public class JobSearchRequest {

    private String projectName;

    private String jobName;

    private int page = 1;

    private int pageSize = 20;

    private String sortBy = "jobName";

    private String sortOrder = "asc";

    public int getOffset() {
        return (page - 1) * pageSize;
    }
}
