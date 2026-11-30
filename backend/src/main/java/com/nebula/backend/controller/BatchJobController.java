package com.nebula.backend.controller;

import com.nebula.backend.dto.*;
import com.nebula.backend.service.GraphVisualizationService;
import com.nebula.backend.service.JobErrorQueryService;
import com.nebula.backend.service.NebulaService;
import com.vesoft.nebula.client.graph.data.ResultSet;
import com.vesoft.nebula.client.graph.net.Session;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@RestController
@RequestMapping("/api")
public class BatchJobController {

    @Autowired
    private NebulaService nebulaService;

    @Autowired
    private JobErrorQueryService jobErrorQueryService;

    @Autowired
    private GraphVisualizationService graphVisualizationService;

    @PostMapping("/jobs/trace")
    public ResponseEntity<JobTraceResponse> traceJob(@Valid @RequestBody JobTraceRequest request) {
        log.info("查询作业链路: jobName={}, projectName={}, upstreamMaxLength={}, downstreamMaxLength={}",
                request.getJobName(), request.getProjectName(),
                request.getUpstreamMaxLength(), request.getDownstreamMaxLength());

        JobTraceResponse response = nebulaService.traceJobPaths(
                request.getJobName(),
                request.getProjectName(),
                request.getUpstreamMaxLength(),
                request.getDownstreamMaxLength()
        );

        // 用统一数据源（Nebula + sqlite）补充链路异常处理记录，保证「链路溯源」与「异常统计」数据一致
        enrichErrorSolutions(response);

        return ResponseEntity.ok(response);
    }

    /** 收集链路中出现的作业名，回填异常处理记录与命中作业数。 */
    private void enrichErrorSolutions(JobTraceResponse response) {
        if (response == null) {
            return;
        }
        Set<String> involved = new LinkedHashSet<>();
        if (response.getTargetJob() != null) {
            involved.add(response.getTargetJob().getJobName());
        }
        collectJobNames(response.getUpstreamPaths(), involved);
        collectJobNames(response.getDownstreamPaths(), involved);

        List<JobErrorRecord> solutions = jobErrorQueryService.findByJobNames(involved);
        response.setErrorSolutions(solutions);
        response.setErrorJobCount((int) solutions.stream()
                .map(JobErrorRecord::getJobName)
                .filter(Objects::nonNull)
                .distinct()
                .count());
    }

    private void collectJobNames(List<List<JobInfo>> paths, Set<String> target) {
        if (paths == null) {
            return;
        }
        for (List<JobInfo> path : paths) {
            if (path == null) {
                continue;
            }
            for (JobInfo job : path) {
                if (job != null) {
                    target.add(job.getJobName());
                }
            }
        }
    }

    @PostMapping("/jobs/topology/image")
    public ResponseEntity<byte[]> generateJobTopologyImage(@Valid @RequestBody JobTraceRequest request) {
        log.info("生成作业拓扑图: jobName={}, projectName={}",
                request.getJobName(), request.getProjectName());

        byte[] imageBytes = graphVisualizationService.generateJobTopologyImage(
                request.getJobName(),
                request.getProjectName(),
                request.getUpstreamMaxLength(),
                request.getDownstreamMaxLength()
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_JPEG);
        headers.setContentDispositionFormData("attachment",
                String.format("%s_topology.jpg", request.getJobName()));

        return ResponseEntity.ok()
                .headers(headers)
                .body(imageBytes);
    }

    @PostMapping("/subsystem/topology/image")
    public ResponseEntity<byte[]> generateSubsystemTopologyImage(@Valid @RequestBody SubsystemTopologyRequest request) {
        log.info("生成子系统拓扑图: projectName={}", request.getProjectName());

        byte[] imageBytes = graphVisualizationService.generateSubsystemTopologyImage(request.getProjectName());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.IMAGE_JPEG);
        headers.setContentDispositionFormData("attachment",
                String.format("%s_topology.jpg", request.getProjectName()));

        return ResponseEntity.ok()
                .headers(headers)
                .body(imageBytes);
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> healthCheck() {
        Map<String, String> response = new HashMap<>();
        response.put("status", "healthy");
        response.put("service", "nebula-backend");
        return ResponseEntity.ok(response);
    }

    @PostMapping("/jobs/topology/graph")
    public ResponseEntity<GraphData> getJobTopologyGraph(@Valid @RequestBody JobTraceRequest request) {
        log.info("获取作业拓扑图数据: jobName={}, projectName={}",
                request.getJobName(), request.getProjectName());

        GraphData graphData = nebulaService.getJobGraphData(
                request.getJobName(),
                request.getProjectName(),
                request.getUpstreamMaxLength(),
                request.getDownstreamMaxLength()
        );

        return ResponseEntity.ok(graphData);
    }

    @PostMapping("/subsystem/topology/graph")
    public ResponseEntity<GraphData> getSubsystemTopologyGraph(@Valid @RequestBody SubsystemTopologyRequest request) {
        log.info("获取子系统拓扑图数据: projectName={}", request.getProjectName());

        GraphData graphData = nebulaService.getSubsystemGraphData(request.getProjectName());

        return ResponseEntity.ok(graphData);
    }

    @PostMapping("/jobs/search")
    public ResponseEntity<JobSearchResponse> searchJobs(@RequestBody JobSearchRequest request) {
        log.info("检索批量作业: projectName={}, jobName={}, page={}, pageSize={}, sortBy={}, sortOrder={}",
                request.getProjectName(), request.getJobName(),
                request.getPage(), request.getPageSize(),
                request.getSortBy(), request.getSortOrder());

        if (request.getPage() < 1) {
            request.setPage(1);
        }
        if (request.getPageSize() < 1 || request.getPageSize() > 100) {
            request.setPageSize(20);
        }

        JobSearchResponse response = nebulaService.searchJobs(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/jobs/export/csv")
    public ResponseEntity<byte[]> exportJobsCsv(@RequestBody JobSearchRequest request) {
        log.info("导出作业CSV: projectName={}, jobName={}, sortBy={}, sortOrder={}",
                request.getProjectName(), request.getJobName(),
                request.getSortBy(), request.getSortOrder());

        List<JobInfo> jobs = nebulaService.searchAllJobs(request);

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            OutputStreamWriter writer = new OutputStreamWriter(baos, StandardCharsets.UTF_8);

            writer.write("\uFEFF");
            writer.write("作业名称,子系统名称,脚本名称\n");

            for (JobInfo job : jobs) {
                writer.write(String.format("%s,%s,%s\n",
                        escapeCsv(job.getJobName()),
                        escapeCsv(job.getProjectName()),
                        escapeCsv(job.getScriptName())
                ));
            }
            writer.flush();

            String filename;
            if (request.getProjectName() != null && !request.getProjectName().isBlank()) {
                filename = request.getProjectName() + "_jobs.csv";
            } else {
                filename = "all_jobs.csv";
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(baos.toByteArray());
        } catch (Exception e) {
            log.error("导出CSV失败: {}", e.getMessage(), e);
            throw new RuntimeException("导出CSV失败: " + e.getMessage(), e);
        }
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    @PostMapping("/files/search")
    public ResponseEntity<FileSearchResponse> searchFiles(@RequestBody FileSearchRequest request) {
        log.info("检索文件: fileName={}, fileCategory={}, page={}, pageSize={}, sortBy={}, sortOrder={}",
                request.getFileName(), request.getFileCategory(),
                request.getPage(), request.getPageSize(),
                request.getSortBy(), request.getSortOrder());

        if (request.getPage() < 1) {
            request.setPage(1);
        }
        if (request.getPageSize() < 1 || request.getPageSize() > 100) {
            request.setPageSize(20);
        }

        FileSearchResponse response = nebulaService.searchFiles(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/files/export/csv")
    public ResponseEntity<byte[]> exportFilesCsv(@RequestBody FileSearchRequest request) {
        log.info("导出文件CSV: fileName={}, fileCategory={}, sortBy={}, sortOrder={}",
                request.getFileName(), request.getFileCategory(),
                request.getSortBy(), request.getSortOrder());

        FileSearchResponse searchResponse = nebulaService.searchFiles(
                FileSearchRequest.builder()
                        .fileName(request.getFileName())
                        .fileCategory(request.getFileCategory())
                        .page(1)
                        .pageSize(10000)
                        .sortBy(request.getSortBy())
                        .sortOrder(request.getSortOrder())
                        .build());

        List<FileInfo> files = searchResponse.getFiles();

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            OutputStreamWriter writer = new OutputStreamWriter(baos, StandardCharsets.UTF_8);

            writer.write("\uFEFF");
            writer.write("文件名称,文件类型,文件分类,描述\n");

            for (FileInfo file : files) {
                writer.write(String.format("%s,%s,%s,%s\n",
                        escapeCsv(file.getFileName()),
                        escapeCsv(file.getFileType()),
                        escapeCsv(file.getFileCategory()),
                        escapeCsv(file.getDescription())
                ));
            }
            writer.flush();

            String filename = "files.csv";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(baos.toByteArray());
        } catch (Exception e) {
            log.error("导出文件CSV失败: {}", e.getMessage(), e);
            throw new RuntimeException("导出文件CSV失败: " + e.getMessage(), e);
        }
    }
}
