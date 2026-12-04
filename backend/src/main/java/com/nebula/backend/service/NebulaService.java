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

    /** 老库可能没有 *_name_cn 属性；查询失败一次后置 false，之后一直走降级查询 */
    private volatile boolean jobCnAvailable = true;
    private volatile boolean jobExtAvailable = true;
    private volatile boolean fileCnAvailable = true;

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

            // 链路中所有作业 -> 回查异常处理记录（job_error）
            Set<String> involvedJobs = new LinkedHashSet<>();
            involvedJobs.add(targetJob.getJobName());
            for (List<JobInfo> path : upstreamPaths) {
                for (JobInfo job : path) {
                    involvedJobs.add(job.getJobName());
                }
            }
            for (List<JobInfo> path : downstreamPaths) {
                for (JobInfo job : path) {
                    involvedJobs.add(job.getJobName());
                }
            }

            List<JobErrorRecord> errorSolutions = fetchErrorSolutions(involvedJobs);
            int errorJobCount = (int) errorSolutions.stream()
                    .map(JobErrorRecord::getJobName)
                    .filter(Objects::nonNull)
                    .distinct()
                    .count();
            log.info("链路异常处理记录命中 - 作业数={}, 记录数={}", errorJobCount, errorSolutions.size());

            return JobTraceResponse.builder()
                    .targetJob(targetJob)
                    .upstreamPathCount(upstreamPaths.size())
                    .upstreamPaths(upstreamPaths)
                    .downstreamPathCount(downstreamPaths.size())
                    .downstreamPaths(downstreamPaths)
                    .errorSolutions(errorSolutions)
                    .errorJobCount(errorJobCount)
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

    /**
     * 按作业名批量回查「异常处理记录」表（标签 job_error）。
     *
     * 表结构：job_name | error_time | error_type | solution
     * VID = "作业名#报错时间"，一个作业可以有多条历史记录。
     *
     * 用 LOOKUP + IN 一次查一批（实测 MATCH 在该标签上返回 0 行，LOOKUP 正常）。
     * 该表不存在或查询失败时返回空列表，绝不影响链路检索主流程。
     */
    public List<JobErrorRecord> fetchErrorSolutions(Collection<String> jobNames) {
        List<JobErrorRecord> records = new ArrayList<>();
        if (jobNames == null || jobNames.isEmpty()) {
            return records;
        }

        List<String> names = jobNames.stream()
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .collect(Collectors.toList());
        if (names.isEmpty()) {
            return records;
        }

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return records;
            }
            executeUseSpace(session);

            int batchSize = 100;
            for (int start = 0; start < names.size(); start += batchSize) {
                List<String> batch = names.subList(start, Math.min(start + batchSize, names.size()));
                String nameList = batch.stream()
                        .map(name -> "\"" + name + "\"")
                        .collect(Collectors.joining(", "));

                String query = String.format(
                        "LOOKUP ON job_error WHERE job_error.job_name IN [%s] YIELD "
                        + "job_error.job_name AS job_name, job_error.error_time AS error_time, "
                        + "job_error.error_type AS error_type, job_error.solution AS solution",
                        nameList);

                ResultSet rs = session.execute(query);
                if (!rs.isSucceeded()) {
                    log.warn("查询异常处理记录失败（可能是 job_error 标签尚未创建）: {}", rs.getErrorMessage());
                    continue;
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String jobName = getStringValue(record, "job_name");
                    if (jobName == null || jobName.isEmpty()) {
                        continue;
                    }
                    records.add(JobErrorRecord.builder()
                            .jobName(jobName)
                            .errorTime(getStringValue(record, "error_time"))
                            .errorType(getStringValue(record, "error_type"))
                            .solution(getStringValue(record, "solution"))
                            .build());
                }
            }
        } catch (Exception e) {
            log.warn("查询异常处理记录异常: {}", e.getMessage());
        } finally {
            if (session != null) {
                session.release();
            }
        }

        // 按报错时间倒序（最新处置经验排在前面）
        records.sort(Comparator.comparing(JobErrorRecord::getErrorTime,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return records;
    }

    /**
     * 取出全量异常处置记录，并回填每个作业所属的子系统（供按子系统统计使用）。
     *
     * 两步：LOOKUP 拉全量记录 -> FETCH PROP ON job 批量取 project_name（按 200 个一批）。
     * 表不存在或异常时返回空列表。
     */
    public List<JobErrorRecord> fetchAllErrorRecords() {
        List<JobErrorRecord> records = new ArrayList<>();
        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return records;
            }
            executeUseSpace(session);

            ResultSet rs = session.execute(
                    "LOOKUP ON job_error YIELD id(vertex) AS vid, job_error.job_name AS job_name, "
                    + "job_error.error_time AS error_time, job_error.error_type AS error_type, "
                    + "job_error.solution AS solution");
            if (!rs.isSucceeded()) {
                log.warn("全量查询异常处理记录失败: {}", rs.getErrorMessage());
                return records;
            }

            Set<String> jobNames = new LinkedHashSet<>();
            for (int i = 0; i < rs.rowsSize(); i++) {
                ResultSet.Record record = rs.rowValues(i);
                String jobName = getStringValue(record, "job_name");
                if (jobName == null || jobName.isEmpty()) {
                    continue;
                }
                records.add(JobErrorRecord.builder()
                        .jobName(jobName)
                        .errorTime(getStringValue(record, "error_time"))
                        .errorType(getStringValue(record, "error_type"))
                        .solution(getStringValue(record, "solution"))
                        .build());
                jobNames.add(jobName);
            }

            Map<String, String> jobToProject = fetchJobProjects(session, jobNames);
            for (JobErrorRecord record : records) {
                String project = jobToProject.get(record.getJobName());
                record.setProjectName(project == null || project.isEmpty() ? "未知子系统" : project);
            }

            records.sort(Comparator.comparing(JobErrorRecord::getErrorTime,
                    Comparator.nullsLast(Comparator.reverseOrder())));
        } catch (Exception e) {
            log.warn("全量查询异常处理记录异常: {}", e.getMessage());
        } finally {
            if (session != null) {
                session.release();
            }
        }
        return records;
    }

    /** 批量取作业所属子系统：jobName -> projectName */
    private Map<String, String> fetchJobProjects(Session session, Collection<String> jobNames) {
        Map<String, String> result = new HashMap<>();
        if (jobNames == null || jobNames.isEmpty()) {
            return result;
        }

        List<String> names = new ArrayList<>(jobNames);
        int batchSize = 200;
        for (int start = 0; start < names.size(); start += batchSize) {
            List<String> batch = names.subList(start, Math.min(start + batchSize, names.size()));
            String vertexList = batch.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));
            try {
                ResultSet rs = session.execute(String.format(
                        "FETCH PROP ON job %s YIELD id(vertex) AS vid, job.project_name AS project_name",
                        vertexList));
                if (!rs.isSucceeded()) {
                    log.warn("批量查询作业所属子系统失败: {}", rs.getErrorMessage());
                    continue;
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String vid = getStringValue(record, "vid");
                    String project = getStringValue(record, "project_name");
                    if (vid != null && !vid.isEmpty()) {
                        result.put(vid, project);
                    }
                }
            } catch (Exception e) {
                log.warn("批量查询作业所属子系统异常: {}", e.getMessage());
            }
        }
        return result;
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
        } catch (Exception e) {
            // 邻居查询失败时降级为空邻接表，不中断链路检索
            log.warn("批量获取邻居失败（降级为空）: direction={}, error={}", direction, e.getMessage());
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

            String query = String.format("FETCH PROP ON job %s YIELD %s, id(vertex) AS vid",
                    vertexList, jobYieldFields());

            ResultSet rs = session.execute(query);
            if (!rs.isSucceeded() && (jobCnAvailable || jobExtAvailable)) {
                jobCnAvailable = false;
                jobExtAvailable = false;
                log.info("job 标签缺少中文名/扩展属性，批量查询降级");
                query = String.format("FETCH PROP ON job %s YIELD %s, id(vertex) AS vid",
                        vertexList, jobYieldFields());
                rs = session.execute(query);
            }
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
                                .jobNameCn(jobCnAvailable ? nullIfNull(getStringValue(record, "job.job_name_cn")) : null)
                                .mainJobName(jobExtAvailable ? nullIfNull(getStringValue(record, "job.main_job_name")) : null)
                                .isFirstNode(jobExtAvailable ? nullIfNull(getStringValue(record, "job.is_first_node")) : null)
                                .alertContact(jobExtAvailable ? nullIfNull(getStringValue(record, "job.alert_contact")) : null)
                                .reportDate(jobExtAvailable ? nullIfNull(getStringValue(record, "job.report_date")) : null)
                                .projectName(getStringValue(record, "job.project_name"))
                                .scriptName(getStringValue(record, "job.script_name"))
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
            String query = String.format("FETCH PROP ON job \"%s\" YIELD %s", jobName, jobYieldFields());
            ResultSet result = session.execute(query);
            if (!result.isSucceeded() && (jobCnAvailable || jobExtAvailable)) {
                // 老库还没有扩展属性：全部降级一次并记住
                jobCnAvailable = false;
                jobExtAvailable = false;
                log.info("job 标签缺少中文名/扩展属性，查询降级");
                query = String.format("FETCH PROP ON job \"%s\" YIELD %s", jobName, jobYieldFields());
                result = session.execute(query);
            }
            if (result.isSucceeded() && result.rowsSize() > 0) {
                ResultSet.Record record = result.rowValues(0);
                String jobNameProp = getStringValue(record, "job.job_name");
                if (jobNameProp == null || jobNameProp.isEmpty()) {
                    jobNameProp = jobName;
                }
                return JobInfo.builder()
                        .jobName(jobNameProp)
                        .jobNameCn(jobCnAvailable ? nullIfNull(getStringValue(record, "job.job_name_cn")) : null)
                        .mainJobName(jobExtAvailable ? nullIfNull(getStringValue(record, "job.main_job_name")) : null)
                        .isFirstNode(jobExtAvailable ? nullIfNull(getStringValue(record, "job.is_first_node")) : null)
                        .alertContact(jobExtAvailable ? nullIfNull(getStringValue(record, "job.alert_contact")) : null)
                        .reportDate(jobExtAvailable ? nullIfNull(getStringValue(record, "job.report_date")) : null)
                        .projectName(getStringValue(record, "job.project_name"))
                        .scriptName(getStringValue(record, "job.script_name"))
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

    /** 按当前可用属性拼 YIELD 子句（老库缺列时自动降级） */
    private String jobYieldFields() {
        StringBuilder sb = new StringBuilder("job.job_name");
        if (jobCnAvailable) {
            sb.append(", job.job_name_cn");
        }
        if (jobExtAvailable) {
            sb.append(", job.main_job_name, job.is_first_node, job.alert_contact, job.report_date");
        }
        sb.append(", job.project_name, job.script_name");
        return sb.toString();
    }

    /** 图库把"空字符串属性"读成字符串 "NULL"，这里统一还原成 null，避免前端显示 NULL */
    private String nullIfNull(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        if (v.isEmpty() || "NULL".equalsIgnoreCase(v)) {
            return null;
        }
        return v;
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

                List<GraphEdge> edges = new ArrayList<>();

                // 1. 查询作业间的依赖边
                List<GraphEdge> depEdges = batchQueryGraphEdges(session, allJobNames);

                // 2. 查询所有作业的文件关联关系
                Map<String, List<String>> jobOutputFiles = new HashMap<>();  // job -> [file_vid]
                Map<String, List<String>> jobInputFiles = new HashMap<>();   // job -> [file_vid]
                Map<String, String> fileToProject = new HashMap<>();         // file_vid -> project_name
                queryJobFileRelations(session, allJobNames, jobOutputFiles, jobInputFiles, fileToProject);

                // 3. 为所有关联文件创建节点
                Set<String> allFileVids = new HashSet<>();
                for (List<String> files : jobOutputFiles.values()) {
                    allFileVids.addAll(files);
                }
                for (List<String> files : jobInputFiles.values()) {
                    allFileVids.addAll(files);
                }
                // 批量获取文件属性
                Map<String, FileInfo> fileInfoMap = batchFetchFileInfo(session, allFileVids);
                for (String fileVid : allFileVids) {
                    FileInfo fi = fileInfoMap.getOrDefault(fileVid, FileInfo.builder().fileName(fileVid).build());
                    nodeMap.put(fileVid, GraphNode.builder()
                            .id(fileVid)
                            .type("file")
                            .label(fi.getFileName() != null ? fi.getFileName() : fileVid)
                            .fileProperties(fi)
                            .build());
                }

                // 4. 添加作业-文件的边关系，并处理跨系统文件传递
                // 跨系统传递模型：源系统作业 -> 输出文件(源系统) -> FILE_TRANSFER -> 输入文件(目标系统) -> 目标系统作业
                // 同系统内部：作业 -> OUTPUT_FILE -> 文件 -> INPUT_FILE -> 作业
                Set<String> createdTargetFileNodes = new HashSet<>();

                // 4.1 OUTPUT_FILE: job -> file（输出文件属于作业所在系统）
                for (Map.Entry<String, List<String>> entry : jobOutputFiles.entrySet()) {
                    String job = entry.getKey();
                    for (String fileVid : entry.getValue()) {
                        edges.add(GraphEdge.builder()
                                .source(job)
                                .target(fileVid)
                                .type("OUTPUT_FILE")
                                .build());
                    }
                }

                // 4.2 处理跨系统文件传递：从DEPENDS_ON_JOB边的src_file/rcv_file属性构建
                // 先收集所有跨系统DEPENDS_ON_JOB边的文件信息
                Map<String, String> rcvFileToTargetJob = new HashMap<>();  // rcv_file -> targetJob
                Map<String, String> rcvFileToTargetProject = new HashMap<>(); // rcv_file -> targetJobProject
                // 同时收集 sourceJob -> (srcFile, rcvFile, targetJob) 的映射，用于兜底
                Map<String, List<CrossSystemDep>> crossSystemDeps = new HashMap<>(); // targetJob -> list of cross deps

                for (GraphEdge edge : depEdges) {
                    if (edge.getSourceFile() != null && !edge.getSourceFile().isEmpty()
                            && edge.getReceivedFile() != null && !edge.getReceivedFile().isEmpty()) {
                        String rcvFile = edge.getReceivedFile();
                        String targetJob = edge.getTarget();

                        rcvFileToTargetJob.put(rcvFile, targetJob);

                        JobInfo targetJobInfo = getJobInfoFromCache(nodeMap, targetJob);
                        if (targetJobInfo != null) {
                            rcvFileToTargetProject.put(rcvFile, targetJobInfo.getProjectName());
                        }

                        crossSystemDeps.computeIfAbsent(targetJob, k -> new ArrayList<>())
                                .add(new CrossSystemDep(edge.getSource(), edge.getSourceFile(), rcvFile));
                    }
                }

                // 记录已成功创建FILE_TRANSFER链路的跨系统依赖，用于兜底判断
                Set<String> createdFileTransferDeps = new HashSet<>(); // "sourceJob|targetJob"

                // 处理INPUT_FILE：区分跨系统和同系统
                for (Map.Entry<String, List<String>> entry : jobInputFiles.entrySet()) {
                    String inputJob = entry.getKey();
                    String inputJobProject = null;
                    JobInfo inputJobInfo = getJobInfoFromCache(nodeMap, inputJob);
                    if (inputJobInfo != null) {
                        inputJobProject = inputJobInfo.getProjectName();
                    }

                    for (String fileVid : entry.getValue()) {
                        // 判断是否为跨系统传递：文件名匹配到某个rcv_file
                        // 1. 先精确匹配
                        String targetJob = rcvFileToTargetJob.get(fileVid);

                        // 2. 精确匹配失败时，尝试模糊匹配（包含关系）
                        if (targetJob == null) {
                            for (Map.Entry<String, String> rcvEntry : rcvFileToTargetJob.entrySet()) {
                                String rcvFile = rcvEntry.getKey();
                                if (fileVid.contains(rcvFile) || rcvFile.contains(fileVid)) {
                                    targetJob = rcvEntry.getValue();
                                    break;
                                }
                            }
                        }

                        // 3. 仍然匹配失败时，检查该作业是否有跨系统依赖，按作业级别匹配
                        if (targetJob == null) {
                            List<CrossSystemDep> deps = crossSystemDeps.get(inputJob);
                            if (deps != null && !deps.isEmpty()) {
                                // 该作业有跨系统依赖，尝试用文件名部分匹配
                                for (CrossSystemDep dep : deps) {
                                    if (fileVid.contains(dep.rcvFile) || dep.rcvFile.contains(fileVid)) {
                                        targetJob = inputJob;
                                        break;
                                    }
                                }
                            }
                        }

                        if (targetJob != null && targetJob.equals(inputJob)) {
                            // 跨系统传递：找到对应的src_file
                            // 遍历depEdges找到rcv_file对应的src_file（支持模糊匹配）
                            String srcFile = null;
                            String sourceJob = null;
                            for (GraphEdge edge : depEdges) {
                                if (inputJob.equals(edge.getTarget())
                                        && edge.getSourceFile() != null && !edge.getSourceFile().isEmpty()
                                        && edge.getReceivedFile() != null && !edge.getReceivedFile().isEmpty()) {
                                    String rcvFile = edge.getReceivedFile();
                                    if (fileVid.equals(rcvFile) || fileVid.contains(rcvFile) || rcvFile.contains(fileVid)) {
                                        srcFile = edge.getSourceFile();
                                        sourceJob = edge.getSource();
                                        break;
                                    }
                                }
                            }

                            if (srcFile != null) {
                                // 查找源文件的实际VID：DEPENDS_ON_JOB.upstream_file_name可能与图中文件VID不一致
                                // 优先从源作业的OUTPUT_FILE边中查找匹配的文件VID
                                String sourceFileVid = srcFile;
                                if (sourceJob != null) {
                                    List<String> outputFiles = jobOutputFiles.get(sourceJob);
                                    if (outputFiles != null) {
                                        for (String outFileVid : outputFiles) {
                                            if (outFileVid.equals(srcFile) || outFileVid.contains(srcFile) || srcFile.contains(outFileVid)) {
                                                sourceFileVid = outFileVid;
                                                break;
                                            }
                                        }
                                    }
                                }

                                // 确保源文件节点在nodeMap中
                                if (!nodeMap.containsKey(sourceFileVid)) {
                                    FileInfo sourceFileInfo = batchFetchFileInfo(session, Set.of(sourceFileVid)).get(sourceFileVid);
                                    if (sourceFileInfo == null) {
                                        sourceFileInfo = FileInfo.builder().fileName(srcFile).build();
                                    }
                                    nodeMap.put(sourceFileVid, GraphNode.builder()
                                            .id(sourceFileVid)
                                            .type("file")
                                            .label(sourceFileInfo.getFileName() != null ? sourceFileInfo.getFileName() : sourceFileVid)
                                            .fileProperties(sourceFileInfo)
                                            .build());
                                }

                                // 创建目标文件节点（目标系统中的接收文件）
                                // 使用recv_前缀区分跨系统接收文件，避免与原始文件节点冲突
                                String targetFileId = "recv_" + fileVid + "_" + inputJobProject;
                                if (!createdTargetFileNodes.contains(targetFileId)) {
                                    createdTargetFileNodes.add(targetFileId);
                                    GraphNode targetFileNode = nodeMap.get(fileVid);
                                    FileInfo targetFileInfo = (targetFileNode != null && targetFileNode.getFileProperties() != null)
                                            ? targetFileNode.getFileProperties() : FileInfo.builder().fileName(fileVid).build();
                                    nodeMap.put(targetFileId, GraphNode.builder()
                                            .id(targetFileId)
                                            .type("file")
                                            .label(targetFileInfo.getFileName() != null ? targetFileInfo.getFileName() : fileVid)
                                            .fileProperties(FileInfo.builder()
                                                    .fileName(targetFileInfo.getFileName())
                                                    .fileType(targetFileInfo.getFileType())
                                                    .fileCategory(targetFileInfo.getFileCategory())
                                                    .description(targetFileInfo.getDescription())
                                                    .projectName(inputJobProject)
                                                    .build())
                                            .build());
                                    // 移除原始文件节点，避免产生孤立节点（该文件已被recv_节点替代）
                                    nodeMap.remove(fileVid);
                                    // 同时移除原始文件的OUTPUT_FILE边（如果之前已添加）
                                    edges.removeIf(e -> "OUTPUT_FILE".equals(e.getType()) && fileVid.equals(e.getTarget()));
                                }

                                // 源文件 -> 目标文件（FILE_TRANSFER）
                                edges.add(GraphEdge.builder()
                                        .source(sourceFileVid)
                                        .target(targetFileId)
                                        .type("FILE_TRANSFER")
                                        .build());
                                // 目标文件 -> 目标作业（INPUT_FILE）
                                edges.add(GraphEdge.builder()
                                        .source(targetFileId)
                                        .target(inputJob)
                                        .type("INPUT_FILE")
                                        .build());

                                // 记录成功创建的跨系统依赖
                                if (sourceJob != null) {
                                    createdFileTransferDeps.add(sourceJob + "|" + inputJob);
                                }
                            } else {
                                // 找不到src_file，按同系统处理
                                edges.add(GraphEdge.builder()
                                        .source(fileVid)
                                        .target(inputJob)
                                        .type("INPUT_FILE")
                                        .build());
                            }
                        } else {
                            // 同系统内部：文件 -> 作业（INPUT_FILE）
                            edges.add(GraphEdge.builder()
                                    .source(fileVid)
                                    .target(inputJob)
                                    .type("INPUT_FILE")
                                    .build());
                        }
                    }
                }

                // 4.3 将文件关联信息设置到作业节点上
                for (Map.Entry<String, List<String>> entry : jobOutputFiles.entrySet()) {
                    GraphNode jobNode = nodeMap.get(entry.getKey());
                    if (jobNode != null) {
                        jobNode.setOutputFiles(entry.getValue());
                    }
                }
                for (Map.Entry<String, List<String>> entry : jobInputFiles.entrySet()) {
                    GraphNode jobNode = nodeMap.get(entry.getKey());
                    if (jobNode != null) {
                        jobNode.setInputFiles(entry.getValue());
                    }
                }

                // 5. 处理 DEPENDS_ON_JOB 边
                for (GraphEdge edge : depEdges) {
                    if (edge.getSourceFile() != null && !edge.getSourceFile().isEmpty()) {
                        // 跨系统依赖：检查是否已成功创建FILE_TRANSFER链路
                        String depKey = edge.getSource() + "|" + edge.getTarget();
                        if (createdFileTransferDeps.contains(depKey)) {
                            // 已有文件节点和边，不再添加 DEPENDS_ON_JOB 边
                        } else {
                            // FILE_TRANSFER链路未成功创建，保留DEPENDS_ON_JOB边作为兜底
                            edges.add(edge);
                        }
                    } else {
                        // 内部依赖：保留 DEPENDS_ON_JOB 边
                        edges.add(edge);
                    }
                }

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

    private void queryJobFileRelations(Session session, Set<String> jobNames,
                                        Map<String, List<String>> jobOutputFiles,
                                        Map<String, List<String>> jobInputFiles,
                                        Map<String, String> fileToProject) {
        if (jobNames == null || jobNames.isEmpty()) {
            return;
        }
        try {
            String vertexList = jobNames.stream()
                    .map(name -> "\"" + name + "\"")
                    .collect(Collectors.joining(", "));

            // OUTPUT_FILE: job -> file
            String outputQuery = String.format(
                    "GO FROM %s OVER OUTPUT_FILE YIELD id($^) AS job, id($$) AS file",
                    vertexList);
            ResultSet outputRs = session.execute(outputQuery);
            if (outputRs.isSucceeded()) {
                for (int i = 0; i < outputRs.rowsSize(); i++) {
                    ResultSet.Record record = outputRs.rowValues(i);
                    String job = getStringValue(record, "job");
                    String file = getStringValue(record, "file");
                    if (job != null && file != null) {
                        jobOutputFiles.computeIfAbsent(job, k -> new ArrayList<>()).add(file);
                    }
                }
            }

            // INPUT_FILE: file -> job (REVERSELY: from job find input files)
            // REVERSELY时: $^ = 遍历起点(job vid), $$ = 遍历到达点(file vid)
            String inputQuery = String.format(
                    "GO FROM %s OVER INPUT_FILE REVERSELY YIELD id($$) AS file, id($^) AS job",
                    vertexList);
            ResultSet inputRs = session.execute(inputQuery);
            if (inputRs.isSucceeded()) {
                for (int i = 0; i < inputRs.rowsSize(); i++) {
                    ResultSet.Record record = inputRs.rowValues(i);
                    String file = getStringValue(record, "file");
                    String job = getStringValue(record, "job");
                    if (job != null && file != null) {
                        jobInputFiles.computeIfAbsent(job, k -> new ArrayList<>()).add(file);
                    }
                }
            }
        } catch (Exception e) {
            // 文件关联查询失败（如 schema 缺失、查询异常）时降级为空，不中断检索/溯源
            log.warn("查询作业文件关系失败（降级为空）: {}", e.getMessage());
        }
    }

    private Map<String, FileInfo> batchFetchFileInfo(Session session, Set<String> fileVids) {
        Map<String, FileInfo> result = new HashMap<>();
        if (fileVids == null || fileVids.isEmpty()) {
            return result;
        }
        try {
            List<String> vidList = new ArrayList<>(fileVids);
            int batchSize = 200;
            for (int b = 0; b < vidList.size(); b += batchSize) {
                int end = Math.min(b + batchSize, vidList.size());
                List<String> batch = vidList.subList(b, end);
                String vertexList = batch.stream()
                        .map(v -> "\"" + v + "\"")
                        .collect(Collectors.joining(", "));
                String fetchQuery = fileCnAvailable
                        ? String.format(
                            "FETCH PROP ON file %s YIELD file.file_name, file.file_name_cn, file.file_type, file.file_category, file.description, file.project_name",
                            vertexList)
                        : String.format(
                            "FETCH PROP ON file %s YIELD file.file_name, file.file_type, file.file_category, file.description, file.project_name",
                            vertexList);
                ResultSet fetchRs = session.execute(fetchQuery);
                if (!fetchRs.isSucceeded() && fileCnAvailable) {
                    fileCnAvailable = false;
                    log.info("file 标签没有 file_name_cn 属性，查询降级（文件中文名不可用）");
                    fetchQuery = String.format(
                            "FETCH PROP ON file %s YIELD file.file_name, file.file_type, file.file_category, file.description, file.project_name",
                            vertexList);
                    fetchRs = session.execute(fetchQuery);
                }
                if (fetchRs.isSucceeded()) {
                    for (int i = 0; i < fetchRs.rowsSize(); i++) {
                        ResultSet.Record record = fetchRs.rowValues(i);
                        String fileName = getStringValue(record, "file.file_name");
                        if (fileName != null && !fileName.isEmpty() && !fileName.equals("NULL")) {
                            result.put(fileName, FileInfo.builder()
                                    .fileName(fileName)
                                    .fileNameCn(fileCnAvailable ? nullIfNull(getStringValue(record, "file.file_name_cn")) : null)
                                    .fileType(getStringValue(record, "file.file_type"))
                                    .fileCategory(getStringValue(record, "file.file_category"))
                                    .description(getStringValue(record, "file.description"))
                                    .projectName(getStringValue(record, "file.project_name"))
                                    .build());
                        }
                    }
                }
            }
        } catch (Exception e) {
            // 文件属性查询失败时降级为空，不中断检索/溯源
            log.warn("批量获取文件信息失败（降级为空）: {}", e.getMessage());
        }
        return result;
    }

    private JobInfo getJobInfoFromCache(Map<String, GraphNode> nodeMap, String jobName) {
        GraphNode node = nodeMap.get(jobName);
        if (node != null && node.getProperties() != null) {
            return node.getProperties();
        }
        return null;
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
                    "GO FROM %s OVER DEPENDS_ON_JOB YIELD id($^) AS src, id($$) AS dst, " +
                    "DEPENDS_ON_JOB.dependency_type AS dep_type, " +
                    "DEPENDS_ON_JOB.upstream_file_name AS src_file, " +
                    "DEPENDS_ON_JOB.received_file_name AS rcv_file",
                    vertexList);

            ResultSet rs = session.execute(query);
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record record = rs.rowValues(i);
                    String src = getStringValue(record, "src");
                    String dst = getStringValue(record, "dst");
                    if (src != null && dst != null && jobNames.contains(dst)) {
                        String srcFile = getStringValue(record, "src_file");
                        String rcvFile = getStringValue(record, "rcv_file");
                        edges.add(GraphEdge.builder()
                                .source(src)
                                .target(dst)
                                .type("DEPENDS_ON_JOB")
                                .sourceFile(srcFile != null && !srcFile.isEmpty() ? srcFile : null)
                                .receivedFile(rcvFile != null && !rcvFile.isEmpty() ? rcvFile : null)
                                .build());
                    }
                }
            }
        } catch (Exception e) {
            // 依赖边查询失败时降级为空，不中断检索/溯源
            log.warn("批量查询图边失败（降级为空）: {}", e.getMessage());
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

    public FileSearchResponse searchFiles(FileSearchRequest request) {
        log.info("开始检索文件 - fileName={}, projectName={}, page={}, pageSize={}",
                request.getFileName(), request.getProjectName(),
                request.getPage(), request.getPageSize());

        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return emptyFileResponse(request);
            }

            executeUseSpace(session);

            List<FileInfo> allFiles = new ArrayList<>();
            try {
                Set<String> fileVids = new HashSet<>();
                ResultSet lookupRs = session.execute(
                        "LOOKUP ON file YIELD id(vertex) AS vid");
                if (lookupRs.isSucceeded()) {
                    for (int i = 0; i < lookupRs.rowsSize(); i++) {
                        String vid = getStringValue(lookupRs.rowValues(i), "vid");
                        if (vid != null && !vid.isEmpty()) {
                            fileVids.add(vid);
                        }
                    }
                }

                // 查询文件关联的作业名称：通过 INPUT_FILE 和 OUTPUT_FILE 边
                Map<String, List<String>> fileToJobs = new HashMap<>();
                try {
                    // OUTPUT_FILE: job -> file，查找所有 OUTPUT_FILE 边
                    ResultSet outputRs = session.execute(
                            "LOOKUP ON OUTPUT_FILE YIELD src(edge) AS job, dst(edge) AS file");
                    if (outputRs.isSucceeded()) {
                        for (int i = 0; i < outputRs.rowsSize(); i++) {
                            ResultSet.Record record = outputRs.rowValues(i);
                            String job = getStringValue(record, "job");
                            String file = getStringValue(record, "file");
                            if (job != null && file != null) {
                                fileToJobs.computeIfAbsent(file, k -> new ArrayList<>()).add(job);
                            }
                        }
                    }
                    // INPUT_FILE: file -> job，查找所有 INPUT_FILE 边
                    ResultSet inputRs = session.execute(
                            "LOOKUP ON INPUT_FILE YIELD src(edge) AS file, dst(edge) AS job");
                    if (inputRs.isSucceeded()) {
                        for (int i = 0; i < inputRs.rowsSize(); i++) {
                            ResultSet.Record record = inputRs.rowValues(i);
                            String file = getStringValue(record, "file");
                            String job = getStringValue(record, "job");
                            if (file != null && job != null) {
                                fileToJobs.computeIfAbsent(file, k -> new ArrayList<>()).add(job);
                            }
                        }
                    }
                } catch (IOErrorException e) {
                    log.error("查询文件关联作业IO异常: {}", e.getMessage());
                }

                if (!fileVids.isEmpty()) {
                    List<String> vidList = new ArrayList<>(fileVids);
                    int batchSize = 200;
                    for (int b = 0; b < vidList.size(); b += batchSize) {
                        int end = Math.min(b + batchSize, vidList.size());
                        List<String> batch = vidList.subList(b, end);
                        String vertexList = batch.stream()
                                .map(v -> "\"" + v + "\"")
                                .collect(Collectors.joining(", "));
                        String fetchQuery = String.format(
                                "FETCH PROP ON file %s YIELD file.file_name, file.file_type, file.file_category, file.description, file.project_name",
                                vertexList);
                        ResultSet fetchRs = session.execute(fetchQuery);
                        if (fetchRs.isSucceeded()) {
                            for (int i = 0; i < fetchRs.rowsSize(); i++) {
                                ResultSet.Record record = fetchRs.rowValues(i);
                                String fileName = getStringValue(record, "file.file_name");
                                if (fileName != null && !fileName.isEmpty() && !fileName.equals("NULL")) {
                                    // FETCH PROP ON file 返回的 VID 就是文件名
                                    List<String> jobs = fileToJobs.getOrDefault(fileName, new ArrayList<>());
                                    allFiles.add(FileInfo.builder()
                                            .fileName(fileName)
                                            .fileType(getStringValue(record, "file.file_type"))
                                            .fileCategory(getStringValue(record, "file.file_category"))
                                            .description(getStringValue(record, "file.description"))
                                            .projectName(getStringValue(record, "file.project_name"))
                                            .jobNames(jobs)
                                            .build());
                                }
                            }
                        }
                    }
                }
            } catch (IOErrorException e) {
                log.error("检索文件IO异常: {}", e.getMessage());
            }

            List<FileInfo> filtered = allFiles;
            if (request.getFileName() != null && !request.getFileName().isBlank()) {
                String lowerKeyword = request.getFileName().toLowerCase();
                filtered = filtered.stream()
                        .filter(f -> f.getFileName() != null && f.getFileName().toLowerCase().contains(lowerKeyword))
                        .collect(Collectors.toList());
            }

            if (request.getFileCategory() != null && !request.getFileCategory().isBlank()) {
                String lowerCategory = request.getFileCategory().toLowerCase();
                filtered = filtered.stream()
                        .filter(f -> f.getFileCategory() != null && f.getFileCategory().toLowerCase().contains(lowerCategory))
                        .collect(Collectors.toList());
            }

            sortFiles(filtered, request.getSortBy(), request.getSortOrder());

            long total = filtered.size();
            int totalPages = (int) Math.ceil((double) total / request.getPageSize());
            int offset = (request.getPage() - 1) * request.getPageSize();
            int end = Math.min(offset + request.getPageSize(), filtered.size());
            List<FileInfo> pagedFiles = offset < end ? filtered.subList(offset, end) : new ArrayList<>();

            return FileSearchResponse.builder()
                    .files(pagedFiles)
                    .total(total)
                    .page(request.getPage())
                    .pageSize(request.getPageSize())
                    .totalPages(totalPages)
                    .build();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("检索文件异常: {}", e.getMessage(), e);
            throw new RuntimeException("检索文件失败: " + e.getMessage(), e);
        } finally {
            if (session != null) {
                session.release();
            }
        }
    }

    private void sortFiles(List<FileInfo> files, String sortBy, String sortOrder) {
        boolean ascending = !"desc".equalsIgnoreCase(sortOrder);

        Comparator<FileInfo> comparator = switch (sortBy.toLowerCase()) {
            case "filetype" -> Comparator.comparing(f -> f.getFileType() != null ? f.getFileType() : "");
            case "filecategory" -> Comparator.comparing(f -> f.getFileCategory() != null ? f.getFileCategory() : "");
            case "projectname" -> Comparator.comparing(f -> f.getProjectName() != null ? f.getProjectName() : "");
            default -> Comparator.comparing(f -> f.getFileName() != null ? f.getFileName() : "");
        };

        if (!ascending) {
            comparator = comparator.reversed();
        }
        files.sort(comparator);
    }

    private FileSearchResponse emptyFileResponse(FileSearchRequest request) {
        return FileSearchResponse.builder()
                .files(new ArrayList<>())
                .total(0)
                .page(request.getPage())
                .pageSize(request.getPageSize())
                .totalPages(0)
                .build();
    }

    /**
     * 跨系统依赖信息，用于记录 DEPENDS_ON_JOB 边中的跨系统文件传递关系
     */
    private static class CrossSystemDep {
        final String sourceJob;
        final String srcFile;
        final String rcvFile;

        CrossSystemDep(String sourceJob, String srcFile, String rcvFile) {
            this.sourceJob = sourceJob;
            this.srcFile = srcFile;
            this.rcvFile = rcvFile;
        }
    }
}
