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
import java.util.stream.Collectors;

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
                throw new RuntimeException("无法获取 NebulaGraph 会话");
            }

            executeUseSpace(session);

            JobInfo targetJob = getJobInfo(session, jobName);
            if (targetJob == null) {
                throw new RuntimeException("作业不存在: " + jobName);
            }
            if (!projectName.equals(targetJob.getProjectName())) {
                throw new RuntimeException("作业 " + jobName + " 不属于子系统 " + projectName + "，实际属于: " + targetJob.getProjectName());
            }

            Map<String, JobInfo> upstreamJobCache = new HashMap<>();
            Map<String, List<String>> upstreamAdj = buildMultiStepAdjacency(
                    session, jobName, upstreamMaxLength, "upstream", upstreamJobCache);

            Map<String, JobInfo> downstreamJobCache = new HashMap<>();
            Map<String, List<String>> downstreamAdj = buildMultiStepAdjacency(
                    session, jobName, downstreamMaxLength, "downstream", downstreamJobCache);

            List<List<JobInfo>> upstreamPaths = buildPathsFromAdjacency(
                    jobName, upstreamAdj, upstreamJobCache, "upstream", upstreamMaxLength);
            List<List<JobInfo>> downstreamPaths = buildPathsFromAdjacency(
                    jobName, downstreamAdj, downstreamJobCache, "downstream", downstreamMaxLength);

            log.info("作业链路溯源完成 - jobName={}, upstreamPaths={}, downstreamPaths={}",
                    jobName, upstreamPaths.size(), downstreamPaths.size());

            return JobTraceResponse.builder()
                    .targetJob(targetJob)
                    .upstreamPathCount(upstreamPaths.size())
                    .upstreamPaths(upstreamPaths)
                    .downstreamPathCount(downstreamPaths.size())
                    .downstreamPaths(downstreamPaths)
                    .build();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("溯源作业链路异常 - jobName={}, error={}", jobName, e.getMessage(), e);
            throw new RuntimeException("溯源作业链路失败: " + e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
    }

    private Map<String, List<String>> buildMultiStepAdjacency(
            Session session, String startJob, int maxDepth, String direction,
            Map<String, JobInfo> jobCache) {
        Map<String, List<String>> adjacency = new HashMap<>();
        Set<String> currentLayer = new HashSet<>();
        currentLayer.add(startJob);
        Set<String> visited = new HashSet<>();
        visited.add(startJob);

        JobInfo startInfo = getJobInfo(session, startJob);
        if (startInfo != null) {
            jobCache.put(startJob, startInfo);
        }

        for (int step = 0; step < maxDepth; step++) {
            if (currentLayer.isEmpty()) {
                break;
            }

            Map<String, List<String>> layerNeighbors = batchGetNeighbors(session, currentLayer, direction);
            Set<String> nextLayer = new HashSet<>();

            for (Map.Entry<String, List<String>> entry : layerNeighbors.entrySet()) {
                String job = entry.getKey();
                List<String> neighbors = entry.getValue();
                adjacency.put(job, neighbors);
                for (String neighbor : neighbors) {
                    if (!visited.contains(neighbor)) {
                        nextLayer.add(neighbor);
                        visited.add(neighbor);
                    }
                }
            }

            if (!nextLayer.isEmpty()) {
                batchFetchJobInfo(session, nextLayer, jobCache);
            }

            currentLayer = nextLayer;
        }

        return adjacency;
    }

    private Map<String, List<String>> batchGetNeighbors(Session session, Set<String> jobNames, String direction) {
        Map<String, List<String>> result = new HashMap<>();
        if (jobNames == null || jobNames.isEmpty()) {
            return result;
        }

        try {
            String vertexList = jobNames.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));

            String query;
            if ("upstream".equals(direction)) {
                query = String.format(
                        "GO FROM %s OVER DEPENDS_ON_JOB REVERSELY YIELD id($^) AS src, id($$) AS dst",
                        vertexList);
            } else {
                query = String.format(
                        "GO FROM %s OVER DEPENDS_ON_JOB YIELD id($^) AS src, id($$) AS dst",
                        vertexList);
            }

            ResultSet rs = session.execute(query);
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String src = getStringValue(record, "src");
                    String dst = getStringValue(record, "dst");
                    if (src != null && dst != null && !dst.equals(src)) {
                        result.computeIfAbsent(src, k -> new ArrayList<>()).add(dst);
                    }
                }
            } else {
                log.warn("批量获取邻居失败: direction={}, error={}", direction, rs.getErrorMessage());
            }
        } catch (IOErrorException e) {
            log.error("批量获取邻居IO异常: direction={}, error={}", direction, e.getMessage());
        }

        return result;
    }

    private void batchFetchJobInfo(Session session, Set<String> jobNames, Map<String, JobInfo> cache) {
        if (jobNames == null || jobNames.isEmpty()) {
            return;
        }

        Set<String> uncached = jobNames.stream()
                .filter(name -> !cache.containsKey(name))
                .collect(Collectors.toSet());
        if (uncached.isEmpty()) {
            return;
        }

        try {
            String vertexList = uncached.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));

            String query = String.format(
                    "FETCH PROP ON job %s YIELD job.job_name, job.project_name, job.script_name, " +
                    "job.status, job.auto_start_time, job.latest_start_time, job.latest_end_time, id(vertex) AS vid",
                    vertexList);

            ResultSet rs = session.execute(query);
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String vid = getStringValue(record, "vid");
                    String jobNameProp = getStringValue(record, "job.job_name");
                    if (jobNameProp == null || jobNameProp.isEmpty()) {
                        jobNameProp = vid;
                    }
                    if (vid != null) {
                        cache.put(vid, JobInfo.builder()
                                .jobName(jobNameProp)
                                .projectName(getStringValue(record, "job.project_name"))
                                .scriptName(getStringValue(record, "job.script_name"))
                                .status(getStringValue(record, "job.status"))
                                .autoStartTime(getStringValue(record, "job.auto_start_time"))
                                .latestStartTime(getStringValue(record, "job.latest_start_time"))
                                .latestEndTime(getStringValue(record, "job.latest_end_time"))
                                .build());
                    }
                }
            } else {
                log.warn("批量获取作业属性失败: error={}", rs.getErrorMessage());
                for (String name : uncached) {
                    JobInfo info = getJobInfo(session, name);
                    if (info != null) {
                        cache.put(name, info);
                    }
                }
            }
        } catch (IOErrorException e) {
            log.error("批量获取作业属性IO异常: error={}", e.getMessage());
            for (String name : uncached) {
                JobInfo info = getJobInfo(session, name);
                if (info != null) {
                    cache.put(name, info);
                }
            }
        }
    }

    private List<List<JobInfo>> buildPathsFromAdjacency(
            String startJob, Map<String, List<String>> adjacency,
            Map<String, JobInfo> jobCache, String direction, int maxDepth) {
        List<List<JobInfo>> paths = new ArrayList<>();
        List<String> currentPath = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        visited.add(startJob);

        buildPathsDFS(startJob, adjacency, jobCache, currentPath, paths, visited, maxDepth, 0);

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

    private void buildPathsDFS(String currentJob, Map<String, List<String>> adjacency,
                               Map<String, JobInfo> jobCache, List<String> currentPath,
                               List<List<JobInfo>> paths, Set<String> visited,
                               int maxDepth, int depth) {
        JobInfo jobInfo = jobCache.get(currentJob);
        if (jobInfo == null) {
            return;
        }
        currentPath.add(currentJob);

        List<String> neighbors = adjacency.get(currentJob);
        if (neighbors == null || neighbors.isEmpty() || depth >= maxDepth) {
            List<JobInfo> path = new ArrayList<>();
            for (String name : currentPath) {
                JobInfo info = jobCache.get(name);
                if (info != null) {
                    path.add(info);
                }
            }
            if (!path.isEmpty()) {
                paths.add(path);
            }
        } else {
            boolean hasUnvisited = false;
            for (String neighbor : neighbors) {
                if (!visited.contains(neighbor)) {
                    hasUnvisited = true;
                    visited.add(neighbor);
                    buildPathsDFS(neighbor, adjacency, jobCache, currentPath, paths, visited, maxDepth, depth + 1);
                    visited.remove(neighbor);
                }
            }
            if (!hasUnvisited) {
                List<JobInfo> path = new ArrayList<>();
                for (String name : currentPath) {
                    JobInfo info = jobCache.get(name);
                    if (info != null) {
                        path.add(info);
                    }
                }
                if (!path.isEmpty()) {
                    paths.add(path);
                }
            }
        }

        currentPath.remove(currentPath.size() - 1);
    }

    public List<JobInfo> getAllJobsInSubsystem(String projectName) {
        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return new ArrayList<>();
            }

            executeUseSpace(session);

            Set<String> jobIds = getJobIdsByProject(session, projectName);
            if (jobIds.isEmpty()) {
                return new ArrayList<>();
            }

            Map<String, JobInfo> cache = new HashMap<>();
            batchFetchJobInfo(session, jobIds, cache);
            return new ArrayList<>(cache.values());
        } catch (Exception e) {
            log.error("获取子系统作业失败: {}", e.getMessage(), e);
            return new ArrayList<>();
        } finally {
            if (session != null) {
                session.release();
            }
        }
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

            executeUseSpace(session);

            Set<String> jobIds = getJobIdsByProject(session, projectName);
            if (jobIds.isEmpty()) {
                result.put("edges", edges);
                return result;
            }

            edges = batchQueryEdges(session, jobIds);
            result.put("edges", edges);
        } catch (Exception e) {
            log.error("获取子系统依赖关系失败: {}", e.getMessage(), e);
            result.put("edges", edges);
        } finally {
            if (session != null) {
                session.release();
            }
        }
        return result;
    }

    private Set<String> getJobIdsByProject(Session session, String projectName) {
        Set<String> jobIds = new HashSet<>();
        try {
            String goQuery = String.format(
                    "GO FROM \"%s\" OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id",
                    projectName);
            ResultSet goResult = session.execute(goQuery);
            if (!goResult.isSucceeded()) {
                log.error("查询子系统作业失败: projectName={}, error={}", projectName, goResult.getErrorMessage());
                return jobIds;
            }
            for (int i = 0; i < goResult.rowsSize(); i++) {
                ResultSet.Record record = goResult.rowValues(i);
                String jobId = getStringValue(record, "job_id");
                if (jobId != null && !jobId.isEmpty()) {
                    jobIds.add(jobId);
                }
            }
        } catch (IOErrorException e) {
            log.error("查询子系统作业IO异常: {}", e.getMessage());
        }
        return jobIds;
    }

    private List<Map<String, String>> batchQueryEdges(Session session, Set<String> jobIds) {
        List<Map<String, String>> edges = new ArrayList<>();
        if (jobIds == null || jobIds.isEmpty()) {
            return edges;
        }

        try {
            String vertexList = jobIds.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));

            String query = String.format(
                    "GO FROM %s OVER DEPENDS_ON_JOB YIELD id($^) AS src, id($$) AS dst",
                    vertexList);

            ResultSet rs = session.execute(query);
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String src = getStringValue(record, "src");
                    String dst = getStringValue(record, "dst");
                    if (src != null && dst != null) {
                        Map<String, String> edge = new HashMap<>();
                        edge.put("source", src);
                        edge.put("target", dst);
                        edges.add(edge);
                    }
                }
            } else {
                log.warn("批量查询边失败: error={}", rs.getErrorMessage());
            }
        } catch (IOErrorException e) {
            log.error("批量查询边IO异常: {}", e.getMessage());
        }

        return edges;
    }

    private JobInfo getJobInfo(Session session, String jobName) {
        try {
            String query = String.format(
                    "FETCH PROP ON job \"%s\" YIELD job.job_name, job.project_name, job.script_name, job.status, " +
                    "job.auto_start_time, job.latest_start_time, job.latest_end_time",
                    jobName);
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

    private void executeUseSpace(Session session) {
        try {
            ResultSet useResult = session.execute("USE " + nebulaConfig.getSpace());
            if (!useResult.isSucceeded()) {
                throw new RuntimeException("使用空间失败: " + useResult.getErrorMessage());
            }
        } catch (IOErrorException e) {
            throw new RuntimeException("使用空间失败: " + e.getMessage(), e);
        }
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

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session != null) {
                executeUseSpace(session);
                List<GraphEdge> edges = batchQueryGraphEdges(session, allJobNames);

                Map<String, FileInfo> fileNodeMap = new HashMap<>();
                List<GraphEdge> fileEdges = queryFileNodesAndEdges(session, allJobNames, nodeMap, fileNodeMap);
                edges.addAll(fileEdges);

                return GraphData.builder()
                        .nodes(new ArrayList<>(nodeMap.values()))
                        .edges(edges)
                        .build();
            }
        } catch (Exception e) {
            log.error("查询拓扑图边异常: {}", e.getMessage());
        } finally {
            if (session != null) {
                session.release();
            }
        }

        return GraphData.builder()
                .nodes(new ArrayList<>(nodeMap.values()))
                .edges(new ArrayList<>())
                .build();
    }

    private List<GraphEdge> batchQueryGraphEdges(Session session, Set<String> jobNames) {
        List<GraphEdge> edges = new ArrayList<>();
        if (jobNames == null || jobNames.isEmpty()) {
            return edges;
        }

        try {
            String vertexList = jobNames.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));

            String query = String.format(
                    "GO FROM %s OVER DEPENDS_ON_JOB YIELD id($^) AS src, id($$) AS dst",
                    vertexList);

            ResultSet rs = session.execute(query);
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String src = getStringValue(record, "src");
                    String dst = getStringValue(record, "dst");
                    if (src != null && dst != null && jobNames.contains(dst)) {
                        edges.add(GraphEdge.builder()
                                .source(src)
                                .target(dst)
                                .type("DEPENDS_ON_JOB")
                                .build());
                    }
                }
            }
        } catch (IOErrorException e) {
            log.error("批量查询图边IO异常: {}", e.getMessage());
        }

        return edges;
    }

    public GraphData getSubsystemGraphData(String projectName) {
        log.info("开始生成子系统拓扑图数据 - projectName={}", projectName);

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return GraphData.builder().build();
            }

            executeUseSpace(session);

            Set<String> allJobIds = getJobIdsByProject(session, projectName);
            if (allJobIds.isEmpty()) {
                throw new RuntimeException("子系统不存在: " + projectName);
            }

            log.info("子系统 {} 找到 {} 个作业节点", projectName, allJobIds.size());

            Map<String, JobInfo> jobCache = new HashMap<>();
            batchFetchJobInfo(session, allJobIds, jobCache);

            Map<String, GraphNode> nodeMap = new HashMap<>();
            for (JobInfo job : jobCache.values()) {
                addNodeIfNotExists(nodeMap, job);
            }

            List<GraphEdge> graphEdges = new ArrayList<>();
            try {
                String vertexList = allJobIds.stream()
                        .map(name -> "\"" + name + "\"")
                        .collect(Collectors.joining(", "));

                String edgeQuery = String.format(
                        "GO FROM %s OVER DEPENDS_ON_JOB YIELD id($^) AS src, id($$) AS dst",
                        vertexList);

                ResultSet edgeResult = session.execute(edgeQuery);
                if (edgeResult.isSucceeded()) {
                    for (int i = 0; i < edgeResult.rowsSize(); i++) {
                        ResultSet.Record record = edgeResult.rowValues(i);
                        String src = getStringValue(record, "src");
                        String dst = getStringValue(record, "dst");
                        if (src != null && dst != null) {
                            graphEdges.add(GraphEdge.builder()
                                    .source(src)
                                    .target(dst)
                                    .type("DEPENDS_ON_JOB")
                                    .build());
                        }
                    }
                }
            } catch (IOErrorException e) {
                log.error("查询子系统边IO异常: {}", e.getMessage());
            }

            return GraphData.builder()
                    .nodes(new ArrayList<>(nodeMap.values()))
                    .edges(graphEdges)
                    .build();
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

    private List<GraphEdge> queryFileNodesAndEdges(Session session, Set<String> jobNames,
                                                    Map<String, GraphNode> nodeMap,
                                                    Map<String, FileInfo> fileNodeMap) {
        List<GraphEdge> fileEdges = new ArrayList<>();
        if (jobNames == null || jobNames.isEmpty()) {
            return fileEdges;
        }

        try {
            String vertexList = jobNames.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));

            String inputFileQuery = String.format(
                    "GO FROM %s OVER INPUT_FILE REVERSELY YIELD id($^) AS file_id, id($$) AS job_id",
                    vertexList);
            ResultSet rs = session.execute(inputFileQuery);
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String fileId = getStringValue(record, "file_id");
                    String jobId = getStringValue(record, "job_id");
                    if (fileId != null && jobId != null && jobNames.contains(jobId)) {
                        addFileNodeIfNotExists(session, nodeMap, fileNodeMap, fileId);
                        fileEdges.add(GraphEdge.builder()
                                .source(fileId)
                                .target(jobId)
                                .type("INPUT_FILE")
                                .build());
                    }
                }
            }

            String outputFileQuery = String.format(
                    "GO FROM %s OVER OUTPUT_FILE YIELD id($^) AS job_id, id($$) AS file_id",
                    vertexList);
            ResultSet rs2 = session.execute(outputFileQuery);
            if (rs2.isSucceeded()) {
                for (int i = 0; i < rs2.rowsSize(); i++) {
                    ResultSet.Record record = rs2.rowValues(i);
                    String jobId = getStringValue(record, "job_id");
                    String fileId = getStringValue(record, "file_id");
                    if (jobId != null && fileId != null && jobNames.contains(jobId)) {
                        addFileNodeIfNotExists(session, nodeMap, fileNodeMap, fileId);
                        fileEdges.add(GraphEdge.builder()
                                .source(jobId)
                                .target(fileId)
                                .type("OUTPUT_FILE")
                                .build());
                    }
                }
            }
        } catch (IOErrorException e) {
            log.error("查询文件节点和边IO异常: {}", e.getMessage());
        }

        return fileEdges;
    }

    private void addFileNodeIfNotExists(Session session, Map<String, GraphNode> nodeMap,
                                         Map<String, FileInfo> fileNodeMap, String fileId) {
        if (nodeMap.containsKey(fileId)) {
            return;
        }

        if (!fileNodeMap.containsKey(fileId)) {
            FileInfo fileInfo = fetchFileInfo(session, fileId);
            if (fileInfo != null) {
                fileNodeMap.put(fileId, fileInfo);
            }
        }

        FileInfo fileInfo = fileNodeMap.get(fileId);
        if (fileInfo != null) {
            String label = fileId;
            if (fileId.contains("-")) {
                label = fileId.substring(0, fileId.indexOf("-"));
            }
            GraphNode node = GraphNode.builder()
                    .id(fileId)
                    .type("file")
                    .label(label)
                    .fileProperties(fileInfo)
                    .build();
            nodeMap.put(fileId, node);
        }
    }

    private FileInfo fetchFileInfo(Session session, String fileId) {
        try {
            String query = String.format(
                    "FETCH PROP ON file \"%s\" YIELD file.file_path, file.file_type, file.file_category, file.description",
                    fileId);
            ResultSet rs = session.execute(query);
            if (rs.isSucceeded() && rs.rowsSize() > 0) {
                ResultSet.Record record = rs.rowValues(0);
                return FileInfo.builder()
                        .filePath(getStringValue(record, "file.file_path"))
                        .fileType(getStringValue(record, "file.file_type"))
                        .fileCategory(getStringValue(record, "file.file_category"))
                        .description(getStringValue(record, "file.description"))
                        .build();
            }
        } catch (Exception e) {
            log.error("获取文件属性异常: fileId={}, error={}", fileId, e.getMessage());
        }
        return null;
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
                return emptyResponse(request);
            }

            executeUseSpace(session);

            Map<String, JobInfo> jobCache = new HashMap<>();

            if (request.getProjectName() != null && !request.getProjectName().isBlank()) {
                Set<String> jobIds = getJobIdsByProject(session, request.getProjectName());
                if (jobIds.isEmpty()) {
                    return emptyResponse(request);
                }
                batchFetchJobInfo(session, jobIds, jobCache);
            } else {
                Set<String> projectNames = new HashSet<>();
                try {
                    ResultSet projects = session.execute(
                            "MATCH (p:project) RETURN id(p) AS project_name LIMIT 100");
                    if (projects.isSucceeded()) {
                        for (int i = 0; i < projects.rowsSize(); i++) {
                            String pn = getStringValue(projects.rowValues(i), "project_name");
                            if (pn != null && !pn.isEmpty()) projectNames.add(pn);
                        }
                    }
                } catch (IOErrorException e) {
                    log.warn("获取工程列表失败: {}", e.getMessage());
                }

                for (String projectName : projectNames) {
                    Set<String> jobIds = getJobIdsByProject(session, projectName);
                    batchFetchJobInfo(session, jobIds, jobCache);
                }
            }

            List<JobInfo> allJobs = new ArrayList<>(jobCache.values());
            List<JobInfo> filtered = filterByJobName(allJobs, request.getJobName());
            if (request.getProjectName() != null && !request.getProjectName().isBlank()) {
                filtered = filterByProjectNameExact(filtered, request.getProjectName());
            }
            sortJobs(filtered, request.getSortBy(), request.getSortOrder());

            long total = filtered.size();
            int totalPages = (int) Math.ceil((double) total / request.getPageSize());
            int offset = request.getOffset();
            int end = Math.min(offset + request.getPageSize(), filtered.size());
            List<JobInfo> pagedJobs = offset < end ? filtered.subList(offset, end) : new ArrayList<>();

            return JobSearchResponse.builder()
                    .jobs(pagedJobs)
                    .total(total)
                    .page(request.getPage())
                    .pageSize(request.getPageSize())
                    .totalPages(totalPages)
                    .build();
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

    private List<JobInfo> filterByJobName(List<JobInfo> jobs, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return new ArrayList<>(jobs);
        }
        String lowerKeyword = keyword.toLowerCase();
        return jobs.stream()
                .filter(job -> job.getJobName() != null && job.getJobName().toLowerCase().contains(lowerKeyword))
                .collect(Collectors.toList());
    }

    private List<JobInfo> filterByProjectNameExact(List<JobInfo> jobs, String projectName) {
        if (projectName == null || projectName.isBlank()) {
            return new ArrayList<>(jobs);
        }
        return jobs.stream()
                .filter(job -> projectName.equals(job.getProjectName()))
                .collect(Collectors.toList());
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

    public List<JobInfo> searchAllJobs(JobSearchRequest request) {
        log.info("导出全部检索作业 - projectName={}, jobName={}, sortBy={}, sortOrder={}",
                request.getProjectName(), request.getJobName(),
                request.getSortBy(), request.getSortOrder());

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return new ArrayList<>();
            }

            executeUseSpace(session);

            Map<String, JobInfo> jobCache = new HashMap<>();

            if (request.getProjectName() != null && !request.getProjectName().isBlank()) {
                Set<String> jobIds = getJobIdsByProject(session, request.getProjectName());
                if (jobIds.isEmpty()) {
                    return new ArrayList<>();
                }
                batchFetchJobInfo(session, jobIds, jobCache);
            } else {
                Set<String> projectNames = new HashSet<>();
                try {
                    ResultSet projects = session.execute(
                            "MATCH (p:project) RETURN id(p) AS project_name LIMIT 100");
                    if (projects.isSucceeded()) {
                        for (int i = 0; i < projects.rowsSize(); i++) {
                            String pn = getStringValue(projects.rowValues(i), "project_name");
                            if (pn != null && !pn.isEmpty()) projectNames.add(pn);
                        }
                    }
                } catch (IOErrorException e) {
                    log.warn("获取工程列表失败: {}", e.getMessage());
                }

                for (String projectName : projectNames) {
                    Set<String> jobIds = getJobIdsByProject(session, projectName);
                    batchFetchJobInfo(session, jobIds, jobCache);
                }
            }

            List<JobInfo> allJobs = new ArrayList<>(jobCache.values());
            List<JobInfo> filtered = filterByJobName(allJobs, request.getJobName());
            if (request.getProjectName() != null && !request.getProjectName().isBlank()) {
                filtered = filterByProjectNameExact(filtered, request.getProjectName());
            }
            sortJobs(filtered, request.getSortBy(), request.getSortOrder());

            return filtered;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("导出检索作业异常: {}", e.getMessage(), e);
            throw new RuntimeException("导出检索作业失败: " + e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
    }
}
