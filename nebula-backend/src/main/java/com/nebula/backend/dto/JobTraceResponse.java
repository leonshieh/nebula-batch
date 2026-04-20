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
public class JobTraceResponse {

    private JobInfo targetJob;
    private int upstreamPathCount;
    private List<List<JobInfo>> upstreamPaths;
    private int downstreamPathCount;
    private List<List<JobInfo>> downstreamPaths;
}
