package com.nebula.backend.service;

import com.nebula.backend.config.NebulaConfig;
import com.nebula.backend.dto.*;
import com.vesoft.nebula.client.graph.data.ResultSet;
import com.vesoft.nebula.client.graph.data.ValueWrapper;
import com.vesoft.nebula.client.graph.exception.IOErrorException;
import com.vesoft.nebula.client.graph.net.Session;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

@Slf4j
@Service
public class NebulaService {

    @Autowired
    private NebulaConfig nebulaConfig;

    @Autowired
    private NebulaPool nebulaPool;

    public JobTraceResponse traceJobPaths(String jobName, String projectName,
                                           int upstreamMaxLength, int downstreamMaxLength) {
        log.info("开始溯源作业链路 - jobName={}, projectName={}, upstreamMaxLength={}, downstreamMaxLength={}",
                jobName, projectName, upstreamMaxLength, downstreamMaxLength);

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                log.error("无法获取 NebulaGraph 会话");
                throw new RuntimeException("无法获取 NebulaGraph 会话");
            }

            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                log.error("使用空间失败: space={}, error={}", nebulaConfig.getSpace(), useResult.getErrorMessage());
                throw new RuntimeException("使用空间失败: " + useResult.getErrorMessage());
            }

            JobInfo targetJob = getJobInfo(session, jobName);
            if (targetJob == null) {
                throw new RuntimeException("作业不存在: " + jobName);
            }
            if (!projectName.equals(targetJob.getProjectName())) {
                throw new RuntimeException("作业 " + jobName + " 不属于子系统 " + projectName + "，实际属于: " + targetJob.getProjectName());
            }
            log.info("目标作业信息: jobName={}, projectName={}", targetJob.getJobName(), targetJob.getProjectName());

            List<List<JobInfo>> upstreamPaths = findPaths(session, jobName, upstreamMaxLength, "upstream");
            log.info("找到上游路径数量: {}", upstreamPaths.size());

            List<List<JobInfo>> downstreamPaths = findPaths(session, jobName, downstreamMaxLength, "downstream");
            log.info("找到下游路径数量: {}", downstreamPaths.size());

            JobTraceResponse response = JobTraceResponse.builder()
                    .targetJob(targetJob)
                    .upstreamPathCount(upstreamPaths.size())
                    .upstreamPaths(upstreamPaths)
                    .downstreamPathCount(downstreamPaths.size())
                    .downstreamPaths(downstreamPaths)
                    .build();

            log.info("作业链路溯源完成 - jobName={}, upstreamPaths={}, downstreamPaths={}",
                    jobName, upstreamPaths.size(), downstreamPaths.size());
            return response;
        } catch (Exception e) {
            log.error("溯源作业链路异常 - jobName={}, error={}", jobName, e.getMessage(), e);
            throw new RuntimeException("溯源作业链路失败: " + e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
    }

    public List<JobInfo> getAllJobsInSubsystem(String projectName) {
        List<JobInfo> jobs = new ArrayList<>();
        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return jobs;
            }

            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                return jobs;
            }

            String goQuery = String.format(
                    "GO FROM \"%s\" OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id",
                    projectName
            );
            ResultSet goResult = session.execute(goQuery);
            if (!goResult.isSucceeded()) {
                log.error("查询子系统作业失败: projectName={}, error={}", projectName, goResult.getErrorMessage());
                return jobs;
            }

            for (int i = 0; i < goResult.rowsSize(); i++) {
                ResultSet.Record record = goResult.rowValues(i);
                String jobId = getStringValue(record, "job_id");
                if (jobId != null && !jobId.isEmpty()) {
                    JobInfo job = getJobInfo(session, jobId);
                    if (job != null) {
                        jobs.add(job);
                    }
                }
            }
        } catch (Exception e) {
            log.error("获取子系统作业失败: {}", e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
        return jobs;
    }

    public Map<String, Object> getAllEdgesInSubsystem(String projectName) {
        Map<String, Object> result = new HashMap<>();
        List<Map<String, String>> edges = new ArrayList<>();
        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                result.put("edges", edges);
                return result;
            }

            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                result.put("edges", edges);
                return result;
            }

            Set<String> jobIds = new HashSet<>();
            String goQuery = String.format(
                    "GO FROM \"%s\" OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id",
                    projectName
            );
            ResultSet goResult = session.execute(goQuery);
            if (!goResult.isSucceeded()) {
                log.error("查询子系统作业失败: projectName={}, error={}", projectName, goResult.getErrorMessage());
                result.put("edges", edges);
                return result;
            }

            for (int i = 0; i < goResult.rowsSize(); i++) {
                ResultSet.Record record = goResult.rowValues(i);
                String jobId = getStringValue(record, "job_id");
                if (jobId != null && !jobId.isEmpty()) {
                    jobIds.add(jobId);
                }
            }

            for (String jobId : jobIds) {
                String edgeQuery = String.format(
                        "GO FROM \"%s\" OVER DEPENDS_ON_JOB YIELD id($$) AS target",
                        jobId
                );
                ResultSet edgeResult = session.execute(edgeQuery);
                if (edgeResult.isSucceeded()) {
                    for (int i = 0; i < edgeResult.rowsSize(); i++) {
                        ResultSet.Record record = edgeResult.rowValues(i);
                        String target = getStringValue(record, "target");
                        if (target != null && !target.isEmpty()) {
                            Map<String, String> edge = new HashMap<>();
                            edge.put("source", jobId);
                            edge.put("target", target);
                            edges.add(edge);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.error("获取子系统依赖关系失败: {}", e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
        result.put("edges", edges);
        return result;
    }

    private JobInfo getJobInfo(Session session, String jobName) {
        try {
            String query = String.format(
                    "FETCH PROP ON job \"%s\" YIELD job.job_name, job.project_name, job.script_name, job.status, " +
                    "job.auto_start_time, job.latest_start_time, job.latest_end_time",
                    jobName
            );
            ResultSet result = session.execute(query);
            if (result.isSucceeded() && result.rowsSize() > 0) {
                ResultSet.Record record = result.rowValues(0);
                String jobNameProp = getStringValue(record, "job.job_name");
                if (jobNameProp == null || jobNameProp.isEmpty()) {
                    jobNameProp = jobName;
                }

                return JobInfo.builder()
                        .jobName(jobNameProp)
                        .projectName(getStringValue(record, "job.project_name"))
                        .scriptName(getStringValue(record, "job.script_name"))
                        .status(getStringValue(record, "job.status"))
                        .autoStartTime(getStringValue(record, "job.auto_start_time"))
                        .latestStartTime(getStringValue(record, "job.latest_start_time"))
                        .latestEndTime(getStringValue(record, "job.latest_end_time"))
                        .build();
            } else {
                String errorMsg = result.isSucceeded() ? "节点不存在" : result.getErrorMessage();
                log.warn("查询作业 {} 信息失败: {}", jobName, errorMsg);
                return null;
            }
        } catch (IOErrorException e) {
            log.error("获取作业信息 IO 异常: jobName={}, error={}", jobName, e.getMessage());
            return null;
        }
    }

    private List<List<JobInfo>> findPaths(Session session, String startJob, int maxDepth, String direction) {
        List<List<JobInfo>> paths = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        dfs(session, startJob, new ArrayList<>(), 0, maxDepth, direction, visited, paths);

        if ("upstream".equals(direction)) {
            List<List<JobInfo>> reversedPaths = new ArrayList<>();
            for (List<JobInfo> path : paths) {
                List<JobInfo> reversed = new ArrayList<>(path);
                Collections.reverse(reversed);
                reversedPaths.add(reversed);
            }
            return reversedPaths;
        }
        return paths;
    }

    private void dfs(Session session, String currentJob, List<JobInfo> currentPath,
                     int depth, int maxDepth, String direction, Set<String> visited,
                     List<List<JobInfo>> paths) {
        if (depth > maxDepth || visited.contains(currentJob)) {
            return;
        }

        visited.add(currentJob);
        JobInfo jobInfo = getJobInfo(session, currentJob);
        if (jobInfo == null) {
            visited.remove(currentJob);
            return;
        }
        currentPath.add(jobInfo);

        List<String> neighbors = getNeighbors(session, currentJob, direction);
        boolean hasNeighbors = !neighbors.isEmpty();

        if (!hasNeighbors || depth == maxDepth) {
            if (!currentPath.isEmpty()) {
                paths.add(new ArrayList<>(currentPath));
            }
        } else {
            for (String neighbor : neighbors) {
                if (!visited.contains(neighbor)) {
                    dfs(session, neighbor, new ArrayList<>(currentPath), depth + 1,
                            maxDepth, direction, new HashSet<>(visited), paths);
                }
            }
        }

        visited.remove(currentJob);
    }

    private List<String> getNeighbors(Session session, String jobName, String direction) {
        List<String> neighbors = new ArrayList<>();
        try {
            String query;
            if ("upstream".equals(direction)) {
                query = String.format(
                        "GO FROM \"%s\" OVER DEPENDS_ON_JOB REVERSELY YIELD id($$) AS upstream_job",
                        jobName
                );
            } else {
                query = String.format(
                        "GO FROM \"%s\" OVER DEPENDS_ON_JOB YIELD id($$) AS downstream_job",
                        jobName
                );
            }

            ResultSet result = session.execute(query);
            if (result.isSucceeded()) {
                String colName = "upstream".equals(direction) ? "upstream_job" : "downstream_job";
                for (int i = 0; i < result.rowsSize(); i++) {
                    ResultSet.Record record = result.rowValues(i);
                    String neighbor = getStringValue(record, colName);
                    if (neighbor != null && !neighbor.isEmpty() && !neighbor.equals(jobName)) {
                        neighbors.add(neighbor);
                    }
                }
                log.debug("获取 {} 邻居: jobName={}, count={}, query={}", direction, jobName, neighbors.size(), query);
            } else {
                log.warn("获取 {} 邻居失败: jobName={}, error={}, query={}", direction, jobName, result.getErrorMessage(), query);
            }
        } catch (IOErrorException e) {
            log.error("获取邻居节点 IO 异常: jobName={}, direction={}, error={}", jobName, direction, e.getMessage());
        }
        return neighbors;
    }

    private String getStringValue(ResultSet.Record record, String fieldName) {
        try {
            ValueWrapper value = record.get(fieldName);
            if (value.isString()) {
                return value.asString();
            }
            return value.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public GraphData getJobGraphData(String jobName, String projectName,
                                      int upstreamMaxLength, int downstreamMaxLength) {
        log.info("开始生成作业拓扑图数据 - jobName={}, projectName={}", jobName, projectName);

        JobTraceResponse traceResponse = traceJobPaths(jobName, projectName, upstreamMaxLength, downstreamMaxLength);

        Map<String, GraphNode> nodeMap = new HashMap<>();
        Set<String> allJobNames = new HashSet<>();

        allJobNames.add(traceResponse.getTargetJob().getJobName());
        addNodeIfNotExists(nodeMap, traceResponse.getTargetJob());

        for (List<JobInfo> path : traceResponse.getUpstreamPaths()) {
            for (JobInfo job : path) {
                allJobNames.add(job.getJobName());
                addNodeIfNotExists(nodeMap, job);
            }
        }

        for (List<JobInfo> path : traceResponse.getDownstreamPaths()) {
            for (JobInfo job : path) {
                allJobNames.add(job.getJobName());
                addNodeIfNotExists(nodeMap, job);
            }
        }

        List<GraphEdge> edges = queryEdgesBetweenNodes(new ArrayList<>(allJobNames));

        GraphData graphData = GraphData.builder()
                .nodes(new ArrayList<>(nodeMap.values()))
                .edges(edges)
                .build();

        log.info("作业拓扑图数据生成完成 - nodes={}, edges={}", nodeMap.size(), edges.size());
        return graphData;
    }

    private List<GraphEdge> queryEdgesBetweenNodes(List<String> jobNames) {
        List<GraphEdge> edges = new ArrayList<>();
        Session session = null;

        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return edges;
            }

            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                return edges;
            }

            for (String jobName : jobNames) {
                String query = String.format(
                        "GO FROM \"%s\" OVER DEPENDS_ON_JOB YIELD id($$) AS target",
                        jobName
                );
                ResultSet result = session.execute(query);
                if (result.isSucceeded()) {
                    for (int i = 0; i < result.rowsSize(); i++) {
                        ResultSet.Record record = result.rowValues(i);
                        String target = getStringValue(record, "target");
                        if (target != null && !target.isEmpty() && jobNames.contains(target)) {
                            edges.add(GraphEdge.builder()
                                    .source(jobName)
                                    .target(target)
                                    .type("DEPENDS_ON_JOB")
                                    .build());
                        }
                    }
                } else {
                    log.warn("查询边失败: source={}, error={}", jobName, result.getErrorMessage());
                }
            }
        } catch (Exception e) {
            log.error("查询边异常: {}", e.getMessage());
        } finally {
            if (session != null) {
                session.release();
            }
        }

        return edges;
    }

    public GraphData getSubsystemGraphData(String projectName) {
        log.info("开始生成子系统拓扑图数据 - projectName={}", projectName);

        Map<String, GraphNode> nodeMap = new HashMap<>();
        List<GraphEdge> graphEdges = new ArrayList<>();
        Session session = null;

        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                log.error("无法获取 NebulaGraph 会话");
                return GraphData.builder().build();
            }

            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                log.error("使用空间失败: {}", useResult.getErrorMessage());
                return GraphData.builder().build();
            }

            Set<String> allJobIds = new HashSet<>();

            String goQuery = String.format(
                    "GO FROM \"%s\" OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id",
                    projectName
            );
            ResultSet goResult = session.execute(goQuery);
            if (!goResult.isSucceeded()) {
                log.error("查询子系统作业失败: projectName={}, error={}", projectName, goResult.getErrorMessage());
                throw new RuntimeException("子系统不存在或查询失败: " + projectName);
            }

            for (int i = 0; i < goResult.rowsSize(); i++) {
                ResultSet.Record record = goResult.rowValues(i);
                String jobId = getStringValue(record, "job_id");
                if (jobId != null && !jobId.isEmpty()) {
                    allJobIds.add(jobId);
                }
            }

            if (allJobIds.isEmpty()) {
                throw new RuntimeException("子系统不存在: " + projectName);
            }

            log.info("子系统 {} 找到 {} 个作业节点", projectName, allJobIds.size());

            for (String jobId : allJobIds) {
                JobInfo job = getJobInfo(session, jobId);
                if (job != null) {
                    addNodeIfNotExists(nodeMap, job);
                }

                String query = String.format(
                        "GO FROM \"%s\" OVER DEPENDS_ON_JOB YIELD id($$) AS target",
                        jobId
                );
                ResultSet result = session.execute(query);
                if (result.isSucceeded()) {
                    for (int i = 0; i < result.rowsSize(); i++) {
                        ResultSet.Record record = result.rowValues(i);
                        String target = getStringValue(record, "target");
                        if (target != null && !target.isEmpty()) {
                            graphEdges.add(GraphEdge.builder()
                                    .source(jobId)
                                    .target(target)
                                    .type("DEPENDS_ON_JOB")
                                    .build());
                        }
                    }
                }
            }

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("生成子系统拓扑图异常: {}", e.getMessage(), e);
            throw new RuntimeException("生成子系统拓扑图失败: " + e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }

        GraphData graphData = GraphData.builder()
                .nodes(new ArrayList<>(nodeMap.values()))
                .edges(graphEdges)
                .build();

        log.info("子系统拓扑图数据生成完成 - nodes={}, edges={}", nodeMap.size(), graphEdges.size());
        return graphData;
    }

    private void addNodeIfNotExists(Map<String, GraphNode> nodeMap, JobInfo job) {
        if (job == null || job.getJobName() == null) {
            return;
        }
        if (!nodeMap.containsKey(job.getJobName())) {
            GraphNode node = GraphNode.builder()
                    .id(job.getJobName())
                    .type("job")
                    .label(job.getJobName())
                    .properties(job)
                    .build();
            nodeMap.put(job.getJobName(), node);
        }
    }

    public JobSearchResponse searchJobs(JobSearchRequest request) {
        log.info("开始检索作业 - projectName={}, jobName={}, page={}, pageSize={}, sortBy={}, sortOrder={}",
                request.getProjectName(), request.getJobName(),
                request.getPage(), request.getPageSize(),
                request.getSortBy(), request.getSortOrder());

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                log.error("无法获取 NebulaGraph 会话");
                return emptyResponse(request);
            }

            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                log.error("使用空间失败: {}", useResult.getErrorMessage());
                return emptyResponse(request);
            }

            List<JobInfo> allJobs;

            if (request.getProjectName() != null && !request.getProjectName().isBlank()) {
                String goQuery = String.format(
                        "GO FROM \"%s\" OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id",
                        request.getProjectName()
                );
                ResultSet goResult = session.execute(goQuery);
                if (!goResult.isSucceeded()) {
                    throw new RuntimeException("子系统不存在: " + request.getProjectName());
                }
                if (goResult.rowsSize() == 0) {
                    return emptyResponse(request);
                }

                allJobs = new ArrayList<>();
                for (int i = 0; i < goResult.rowsSize(); i++) {
                    ResultSet.Record record = goResult.rowValues(i);
                    String jobId = getStringValue(record, "job_id");
                    if (jobId != null && !jobId.isEmpty()) {
                        JobInfo job = getJobInfo(session, jobId);
                        if (job != null) {
                            allJobs.add(job);
                        }
                    }
                }
            } else {
                allJobs = getAllProjectJobs(session);
            }

            List<JobInfo> filtered = filterByJobName(allJobs, request.getJobName());

            sortJobs(filtered, request.getSortBy(), request.getSortOrder());

            long total = filtered.size();
            int totalPages = (int) Math.ceil((double) total / request.getPageSize());
            int offset = request.getOffset();
            int end = Math.min(offset + request.getPageSize(), filtered.size());
            List<JobInfo> pagedJobs = offset < end ? filtered.subList(offset, end) : new ArrayList<>();

            JobSearchResponse response = JobSearchResponse.builder()
                    .jobs(pagedJobs)
                    .total(total)
                    .page(request.getPage())
                    .pageSize(request.getPageSize())
                    .totalPages(totalPages)
                    .build();

            log.info("作业检索完成 - total={}, page={}, totalPages={}, returned={}",
                    total, request.getPage(), totalPages, pagedJobs.size());
            return response;

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("检索作业异常: {}", e.getMessage(), e);
            throw new RuntimeException("检索作业失败: " + e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
    }

    private List<JobInfo> getAllProjectJobs(Session session) {
        List<JobInfo> jobs = new ArrayList<>();
        try {
            Set<String> projectNames = new HashSet<>();
            ResultSet projects = session.execute(
                    "MATCH (p:project) RETURN id(p) AS project_name LIMIT 100"
            );
            if (projects.isSucceeded()) {
                for (int i = 0; i < projects.rowsSize(); i++) {
                    String pn = getStringValue(projects.rowValues(i), "project_name");
                    if (pn != null && !pn.isEmpty()) projectNames.add(pn);
                }
            }

            for (String projectName : projectNames) {
                String goQuery = String.format(
                        "GO FROM \"%s\" OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id",
                        projectName
                );
                ResultSet goResult = session.execute(goQuery);
                if (goResult.isSucceeded()) {
                    for (int i = 0; i < goResult.rowsSize(); i++) {
                        String jobId = getStringValue(goResult.rowValues(i), "job_id");
                        if (jobId != null && !jobId.isEmpty()) {
                            JobInfo job = getJobInfo(session, jobId);
                            if (job != null) {
                                jobs.add(job);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("获取所有作业失败: {}", e.getMessage());
        }
        return jobs;
    }

    private List<JobInfo> filterByJobName(List<JobInfo> jobs, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return new ArrayList<>(jobs);
        }
        String lowerKeyword = keyword.toLowerCase();
        List<JobInfo> result = new ArrayList<>();
        for (JobInfo job : jobs) {
            if (job.getJobName() != null && job.getJobName().toLowerCase().contains(lowerKeyword)) {
                result.add(job);
            }
        }
        return result;
    }

    private void sortJobs(List<JobInfo> jobs, String sortBy, String sortOrder) {
        boolean ascending = !"desc".equalsIgnoreCase(sortOrder);

        Comparator<JobInfo> comparator = switch (sortBy.toLowerCase()) {
            case "projectname" -> Comparator.comparing(j -> j.getProjectName() != null ? j.getProjectName() : "");
            case "scriptname" -> Comparator.comparing(j -> j.getScriptName() != null ? j.getScriptName() : "");
            case "status" -> Comparator.comparing(j -> j.getStatus() != null ? j.getStatus() : "");
            default -> Comparator.comparing(j -> j.getJobName() != null ? j.getJobName() : "");
        };

        if (!ascending) {
            comparator = comparator.reversed();
        }
        jobs.sort(comparator);
    }

    private JobSearchResponse emptyResponse(JobSearchRequest request) {
        return JobSearchResponse.builder()
                .jobs(new ArrayList<>())
                .total(0)
                .page(request.getPage())
                .pageSize(request.getPageSize())
                .totalPages(0)
                .build();
    }
}
