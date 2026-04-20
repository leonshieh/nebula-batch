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

            String query = String.format(
                    "LOOKUP ON job WHERE job.project_name == \"%s\" YIELD id(vertex) AS job_id, " +
                    "job.job_name AS job_name, job.project_name AS proj_name, job.script_name AS script_name, " +
                    "job.status AS status, job.auto_start_time AS auto_start_time, " +
                    "job.latest_start_time AS latest_start_time, job.latest_end_time AS latest_end_time",
                    projectName
            );
            ResultSet result = session.execute(query);
            if (result.isSucceeded()) {
                for (int i = 0; i < result.rowsSize(); i++) {
                    ResultSet.Record record = result.rowValues(i);
                    JobInfo job = JobInfo.builder()
                            .jobName(getStringValue(record, "job_name"))
                            .projectName(getStringValue(record, "proj_name"))
                            .scriptName(getStringValue(record, "script_name"))
                            .status(getStringValue(record, "status"))
                            .autoStartTime(getStringValue(record, "auto_start_time"))
                            .latestStartTime(getStringValue(record, "latest_start_time"))
                            .latestEndTime(getStringValue(record, "latest_end_time"))
                            .build();
                    if (job.getJobName() != null && !job.getJobName().isEmpty()) {
                        jobs.add(job);
                    }
                }
            } else {
                log.error("查询子系统作业失败: {}", result.getErrorMessage());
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

            String query = String.format(
                    "LOOKUP ON DEPENDS_ON_JOB YIELD edge AS e, " +
                    "src(e) AS source, dst(e) AS target"
            );
            ResultSet resultSet = session.execute(query);
            if (resultSet.isSucceeded()) {
                for (int i = 0; i < resultSet.rowsSize(); i++) {
                    ResultSet.Record record = resultSet.rowValues(i);
                    String sourceJob = getStringValue(record, "source");
                    String targetJob = getStringValue(record, "target");
                    Map<String, String> edge = new HashMap<>();
                    edge.put("source", sourceJob);
                    edge.put("target", targetJob);
                    edges.add(edge);
                }
            } else {
                log.error("查询子系统依赖关系失败: {}", resultSet.getErrorMessage());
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
                return JobInfo.builder()
                        .jobName(jobName)
                        .projectName("")
                        .scriptName(jobName)
                        .status("")
                        .build();
            }
        } catch (IOErrorException e) {
            log.error("获取作业信息 IO 异常: jobName={}, error={}", jobName, e.getMessage());
            return JobInfo.builder()
                    .jobName(jobName)
                    .projectName("")
                    .scriptName(jobName)
                    .status("")
                    .build();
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
        if (jobInfo != null) {
            currentPath.add(jobInfo);
        }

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

            Set<String> startingJobIds = new HashSet<>();

            if ("ENGINEER_A".equals(projectName)) {
                for (int i = 1; i <= 300; i++) {
                    startingJobIds.add("job_A_exp_PRF_CUST_" + i);
                    startingJobIds.add("job_A_load_PRF_CONF_" + i);
                    startingJobIds.add("job_A_cd_PRF_DESK_" + i);
                    startingJobIds.add("job_A_exp_IFM_P01_" + i);
                    startingJobIds.add("job_A_load_IFM_P01_" + i);
                    startingJobIds.add("job_A_cd_IFM_P01_" + i);
                }
            } else if ("ENGINEER_B".equals(projectName)) {
                for (int i = 1; i <= 300; i++) {
                    startingJobIds.add("job_B_exp_PRF_APPL_" + i);
                    startingJobIds.add("job_B_exp_PRF_COPR_" + i);
                    startingJobIds.add("job_B_exp_PRF_CS_" + i);
                    startingJobIds.add("job_B_exp_PRF_DESK_" + i);
                    startingJobIds.add("job_B_exp_PRF_CMNTY_" + i);
                    startingJobIds.add("job_B_exp_IFM_P03_" + i);
                }
            } else if ("ENGINEER_C".equals(projectName)) {
                for (int i = 1; i <= 300; i++) {
                    startingJobIds.add("job_C_exp_PRF_APPL_" + i);
                    startingJobIds.add("job_C_exp_PRF_COPR_" + i);
                    startingJobIds.add("job_C_exp_PRF_CS_" + i);
                    startingJobIds.add("job_C_exp_PRF_DESK_" + i);
                    startingJobIds.add("job_C_exp_PRF_CMNTY_" + i);
                    startingJobIds.add("job_C_exp_IFM_P03_" + i);
                }
            } else {
                startingJobIds.add("job_A_exp_PRF_CUST_21");
            }

            Set<String> allJobIds = new HashSet<>();

            for (String jobId : startingJobIds) {
                JobInfo job = getJobInfo(session, jobId);
                if (job != null) {
                    allJobIds.add(jobId);
                }
            }

            log.info("找到 {} 个作业节点", allJobIds.size());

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

        } catch (Exception e) {
            log.error("生成子系统拓扑图异常: {}", e.getMessage(), e);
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
}
