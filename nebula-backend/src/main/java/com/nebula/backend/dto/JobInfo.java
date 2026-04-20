package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobInfo {

    private String jobName;
    private String projectName;
    private String scriptName;
    private String status;
    private String autoStartTime;
    private String latestStartTime;
    private String latestEndTime;
}
