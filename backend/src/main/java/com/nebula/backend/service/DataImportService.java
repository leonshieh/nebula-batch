package com.nebula.backend.service;

import com.vesoft.nebula.client.graph.data.ResultSet;
import com.vesoft.nebula.client.graph.data.ValueWrapper;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import com.vesoft.nebula.client.graph.net.Session;
import com.nebula.backend.config.NebulaConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 后台管理：CSV 批量导入（作业 / 链路 / 异常记录）。
 *
 * <p>三种导入共用一个流程：解析 → 逐行校验 → （dryRun 只回预览）→ 批量写入。
 * 写入走 NebulaGraph 的多值 INSERT（一次 100 行），异常记录额外双写本地 sqlite，
 * 保证「异常统计」页面立刻可见、重启不丢。
 *
 * <p>CSV 编码：优先 UTF-8（容忍 Excel 导出的 BOM），解不出来按 GB18030 重试，
 * 这样中文 Excel「另存为 CSV」直接上传也能用。
 */
@Slf4j
@Service
public class DataImportService {

    /** 单次导入行数上限，避免一个超大文件把图库和后端拖死 */
    /** 单次导入行数上限：可用环境变量 IMPORT_MAX_ROWS 覆盖（默认 20 万） */
    @Value("${import.max-rows:200000}")
    private int maxRows;
    private static final int WRITE_BATCH = 200;
    private static final int MAX_ERRORS = 200;

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern DATE_ONLY = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern MULTI_SPACE = Pattern.compile("[\\s,;，；]+");

    private final NebulaPool nebulaPool;
    private final NebulaConfig nebulaConfig;
    private final String jobErrorDb;

    public DataImportService(NebulaPool nebulaPool,
                             NebulaConfig nebulaConfig,
                             @Value("${job_error.db:/app/data/job_error.sqlite}") String jobErrorDb) {
        this.nebulaPool = nebulaPool;
        this.nebulaConfig = nebulaConfig;
        this.jobErrorDb = jobErrorDb;
    }

    // ============================================================ 作业 / 链路

    /** 作业 CSV：作业名称 + 子系统名称（+ 脚本名称、操作步骤序号、依赖作业）。 */
    public Map<String, Object> importJobs(byte[] content, boolean dryRun) {
        return importJobs(content, dryRun, false);
    }

    /**
     * @param sync true = 按表对齐：本文件涉及的子系统里，表里没有的作业会被删除，
     *             这些作业的旧依赖边也会清理后按表重建
     */
    public Map<String, Object> importJobs(byte[] content, boolean dryRun, boolean sync) {
        CsvTable table = CsvTable.parse(content);
        checkRowLimit(table);

        // 既支持本项目自己的列名，也支持「批量调度表」那种写法：
        //   作业名 / 作业描述 / 系统编号 / 父作业
        int cJob = table.requireColumn("作业名称", "作业名", "job_name", "jobname", "作业代码");
        int cProject = table.requireColumn("子系统名称", "系统编号", "系统", "工程名称",
                "project_name", "projectname", "subsystem", "syscode");
        int cScript = table.findColumn("脚本名称", "脚本", "script_name", "scriptname");
        int cJobCn = table.findColumn("中文名称", "中文名", "作业描述", "作业说明", "描述",
                "job_name_cn", "name_cn", "description");
        int cScriptId = table.findColumn("操作步骤序号", "步骤序号", "序号", "script_id", "scriptid");
        int cUpstream = table.findColumn("依赖作业", "父作业", "上游作业", "上游", "前置作业",
                "upstream_job", "upstream", "parent", "parents");
        // 调度表的扩展列：只作为作业属性保存，不参与链路计算
        int cMainJob = table.findColumn("主作业名", "主作业", "main_job_name", "main_job");
        int cFirstNode = table.findColumn("是否首节点", "首节点", "is_first_node", "first_node");
        int cContact = table.findColumn("告警联系人", "联系人", "alert_contact", "contact");
        int cReportDate = table.findColumn("报表日期", "report_date");

        List<Map<String, Object>> errors = new ArrayList<>();
        Map<String, JobRow> jobs = new LinkedHashMap<>();
        Set<String> projects = new LinkedHashSet<>();
        int total = 0;

        for (int i = 0; i < table.rows.size(); i++) {
            int line = i + 2; // 第 1 行是表头
            String[] row = table.rows.get(i);
            total++;

            String job = cell(row, cJob);
            String project = cell(row, cProject);

            if (job.isEmpty()) {
                addError(errors, line, "作业名称为空");
                continue;
            }
            if (job.length() > 255) {
                addError(errors, line, "作业名称超过 255 字符（VID 上限）");
                continue;
            }
            if (project.isEmpty()) {
                addError(errors, line, "子系统名称为空");
                continue;
            }
            if (project.length() > 255) {
                addError(errors, line, "子系统名称超过 255 字符");
                continue;
            }

            JobRow jr = new JobRow();
            jr.jobName = job;
            jr.projectName = project;
            jr.jobNameCn = cell(row, cJobCn);
            jr.mainJobName = cell(row, cMainJob);
            jr.isFirstNode = cell(row, cFirstNode);
            jr.alertContact = cell(row, cContact);
            jr.reportDate = cell(row, cReportDate);
            jr.scriptName = cell(row, cScript).isEmpty() ? job : cell(row, cScript);
            jr.scriptId = cell(row, cScriptId).isEmpty() ? "0" : cell(row, cScriptId);
            jr.upstream = new ArrayList<>();
            String ups = cell(row, cUpstream);
            if (!ups.isEmpty()) {
                for (String u : MULTI_SPACE.split(ups)) {
                    String name = u.trim();
                    if (name.isEmpty() || name.equals(job)) {
                        continue;
                    }
                    if (!jr.upstream.contains(name)) {
                        jr.upstream.add(name);
                    }
                }
            }

            if (jobs.containsKey(job)) {
                // 同名作业以最后一行为准，避免一个文件里重复定义打乱链路
                jobs.put(job, jr);
                addError(errors, line, "作业「" + job + "」在文件内重复，已按最后一行覆盖");
            } else {
                jobs.put(job, jr);
            }
            projects.add(project);
        }

        Map<String, Object> result = baseResult("jobs", dryRun, table, total, jobs.size(), errors);
        result.put("preview", previewJobs(jobs.values(), 20));

        int depCount = jobs.values().stream().mapToInt(j -> j.upstream.size()).sum();
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("jobs", jobs.size());
        stats.put("projects", projects.size());
        stats.put("dependencies", depCount);
        result.put("stats", stats);

        // 同步模式：先算出「本文件涉及的子系统里、表里已经没有的作业」
        List<String> toDelete = new ArrayList<>();
        if (sync) {
            List<String> existing = existingJobNames(projects);
            for (String e : existing) {
                if (!jobs.containsKey(e)) {
                    toDelete.add(e);
                }
            }
            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("existing", existing.size());
            plan.put("toDelete", toDelete.size());
            plan.put("toCreate", jobs.size() - (existing.size() - toDelete.size()));
            plan.put("sample", toDelete.subList(0, Math.min(50, toDelete.size())));
            result.put("syncPlan", plan);
        }

        if (!dryRun) {
            result.put("write", writeJobs(jobs, projects, sync, toDelete));
        }
        return result;
    }

    /**
     * 单条写入异常处理记录（供 dd-bridge 等外部入口使用）。
     * VID = 作业名#报错时间，时间归一化到分钟，同一作业同一分钟重复写入即覆盖。
     */
    public Map<String, Object> saveErrorRecord(String jobName, String errorTime,
                                               String errorType, String solution, boolean dryRun) {
        String job = jobName == null ? "" : jobName.trim();
        if (job.isEmpty()) {
            throw new ImportException("作业名不能为空");
        }
        if (job.length() > 255) {
            throw new ImportException("作业名超过 255 字符");
        }
        String time = normalizeErrorTime(errorTime == null ? "" : errorTime.trim());
        if (time == null) {
            throw new ImportException("报错时间格式不对，示例：2026-12-12 08:00（也支持 2026-12-12 / 12-12 08:00）");
        }
        String type = errorType == null ? "" : errorType.trim();
        String sol = solution == null ? "" : solution.trim();
        if (sol.length() > 2000) {
            sol = sol.substring(0, 2000) + "…";
        }

        boolean jobExists = lookupExistingJobs(Collections.singletonList(job)).containsKey(job);
        String vid = job + "#" + time;
        boolean exists = errorRecordExists(vid);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", vid);
        out.put("jobName", job);
        out.put("errorTime", time);
        out.put("errorType", type);
        out.put("solution", sol);
        out.put("jobExists", jobExists);
        out.put("overwrites", exists);
        if (!jobExists) {
            throw new ImportException("作业不存在：" + job + "（请先核对作业名，或用搜索确认后再录）");
        }
        if (dryRun) {
            out.put("dryRun", true);
            return out;
        }

        ErrorRow er = new ErrorRow();
        er.jobName = job;
        er.errorTime = time;
        er.errorType = type;
        er.solution = sol;
        out.put("dryRun", false);
        out.put("write", writeErrors(Collections.singletonList(er)));
        return out;
    }

    /** 报错时间归一化到分钟：2026-12-12 08:00:00 / 2026-12-12 08:00 / 2026-12-12 / 12-12 08:00 / 08:30 */
    private String normalizeErrorTime(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String s = raw.replace('年', '-').replace('月', '-').replace("日", "")
                .replace('/', '-').replace('.', '-').replace('T', ' ').trim();
        s = s.replaceAll("\\s+", " ");

        if (s.matches("\\d{1,2}:\\d{2}")) {
            s = java.time.LocalDate.now() + " " + s;
        } else if (s.matches("\\d{1,2}-\\d{1,2}.*")) {
            s = java.time.Year.now().getValue() + "-" + s;
        }
        if (s.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) {
            s = s + " 00:00";
        }
        for (String pattern : new String[]{"yyyy-M-d H:m:s", "yyyy-M-d H:m"}) {
            try {
                LocalDateTime dt = LocalDateTime.parse(s,
                        java.time.format.DateTimeFormatter.ofPattern(pattern));
                return dt.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            } catch (Exception ignored) {
                // 换下一个格式
            }
        }
        return null;
    }

    private boolean errorRecordExists(String vid) {
        Session session = null;
        try {
            session = openSession();
            ResultSet rs = session.execute("FETCH PROP ON job_error " + quote(vid) + " YIELD job_error.job_name");
            return rs.isSucceeded() && rs.rowsSize() > 0;
        } catch (Exception e) {
            log.warn("查询异常记录失败: {}", e.getMessage());
            return false;
        } finally {
            release(session);
        }
    }

    /**
     * 导出某个子系统的作业及其依赖，格式与导入模板一致，可直接再导入（用于误删回滚）。
     */
    public String exportJobsCsv(String projectName) {
        if (projectName == null || projectName.isBlank()) {
            throw new ImportException("projectName 不能为空");
        }
        String project = projectName.trim();
        List<String> vids = listJobNames(project);
        if (vids.isEmpty()) {
            return "作业名称,中文名称,主作业名,是否首节点,告警联系人,报表日期,子系统名称,脚本名称,依赖作业\n";
        }
        Map<String, String[]> rows = new LinkedHashMap<>();   // job -> props
        Map<String, List<String>> deps = new HashMap<>();

        Session session = null;
        try {
            session = openSession();
            for (List<String> batch : chunks(vids, WRITE_BATCH)) {
                StringBuilder in = new StringBuilder();
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) {
                        in.append(", ");
                    }
                    in.append(quote(batch.get(i)));
                }
                ResultSet rs = session.execute("FETCH PROP ON job " + in
                        + " YIELD job.job_name, job.job_name_cn, job.main_job_name, job.is_first_node,"
                        + " job.alert_contact, job.report_date, job.project_name, job.script_name");
                if (!rs.isSucceeded()) {
                    throw new ImportException("导出作业失败: " + rs.getErrorMessage());
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record r = rs.rowValues(i);
                    String name = str(r, "job.job_name");
                    if (name == null || name.isEmpty()) {
                        continue;
                    }
                    rows.put(name, new String[]{
                            nz(str(r, "job.job_name_cn")), nz(str(r, "job.main_job_name")),
                            nz(str(r, "job.is_first_node")), nz(str(r, "job.alert_contact")),
                            nz(str(r, "job.report_date")),
                            nz(str(r, "job.project_name")).isEmpty() ? project : str(r, "job.project_name"),
                            nz(str(r, "job.script_name"))});
                }
            }
            for (List<String> batch : chunks(vids, 500)) {
                StringBuilder from = new StringBuilder();
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) {
                        from.append(", ");
                    }
                    from.append(quote(batch.get(i)));
                }
                ResultSet rs = session.execute("GO FROM " + from
                        + " OVER DEPENDS_ON_JOB YIELD src(edge) AS s, dst(edge) AS d");
                if (!rs.isSucceeded()) {
                    continue;
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    String s = str(rs.rowValues(i), "s");
                    String d = str(rs.rowValues(i), "d");
                    if (s != null && d != null) {
                        deps.computeIfAbsent(s, k -> new ArrayList<>()).add(d);
                    }
                }
            }
        } catch (ImportException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportException("导出作业失败: " + e.getMessage());
        } finally {
            release(session);
        }

        StringBuilder csv = new StringBuilder();
        csv.append("作业名称,中文名称,主作业名,是否首节点,告警联系人,报表日期,子系统名称,脚本名称,依赖作业\n");
        for (Map.Entry<String, String[]> e : rows.entrySet()) {
            String[] p = e.getValue();
            List<String> up = deps.get(e.getKey());
            csv.append(csvCell(e.getKey())).append(',')
                    .append(csvCell(p[0])).append(',')
                    .append(csvCell(p[1])).append(',')
                    .append(csvCell(p[2])).append(',')
                    .append(csvCell(p[3])).append(',')
                    .append(csvCell(p[4])).append(',')
                    .append(csvCell(p[5])).append(',')
                    .append(csvCell(p[6])).append(',')
                    .append(csvCell(up == null ? "" : String.join(" ", up)))
                    .append('\n');
        }
        return csv.toString();
    }

    private String nz(String v) {
        return v == null ? "" : v;
    }

    private String csvCell(String v) {
        if (v == null) {
            return "";
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    /** 列出某个子系统下全部作业名（供批量同步比对） */
    public List<String> listJobNames(String projectName) {
        List<String> names = new ArrayList<>();
        if (projectName == null || projectName.isBlank()) {
            return names;
        }
        Session session = null;
        try {
            session = openSession();
            String q = "GO FROM " + quote(projectName.trim())
                    + " OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id";
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded()) {
                throw new ImportException("查询作业列表失败: " + rs.getErrorMessage());
            }
            for (int i = 0; i < rs.rowsSize(); i++) {
                String v = str(rs.rowValues(i), "job_id");
                if (v != null && !v.isEmpty()) {
                    names.add(v);
                }
            }
        } catch (ImportException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportException("查询作业列表失败: " + e.getMessage());
        } finally {
            release(session);
        }
        return names;
    }

    /** 批量删除作业（DELETE VERTEX ... WITH EDGE 会连带删除关联边） */
    public Map<String, Object> deleteJobs(List<String> jobs) {
        Map<String, Object> out = new LinkedHashMap<>();
        int deleted = 0;
        int failed = 0;
        if (jobs == null || jobs.isEmpty()) {
            out.put("deleted", 0);
            out.put("failed", 0);
            return out;
        }
        Session session = null;
        try {
            session = openSession();
            for (List<String> batch : chunks(jobs, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("DELETE VERTEX ");
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) {
                        q.append(", ");
                    }
                    q.append(quote(batch.get(i)));
                }
                q.append(" WITH EDGE");
                if (exec(session, q.toString())) {
                    deleted += batch.size();
                } else {
                    failed += batch.size();
                }
            }
        } catch (Exception e) {
            throw new ImportException("删除作业失败: " + e.getMessage());
        } finally {
            release(session);
        }
        out.put("deleted", deleted);
        out.put("failed", failed);
        return out;
    }

    /** 查询这些子系统下已有的作业名 */
    private List<String> existingJobNames(Set<String> projects) {
        List<String> names = new ArrayList<>();
        if (projects.isEmpty()) {
            return names;
        }
        Session session = null;
        try {
            session = openSession();
            for (List<String> batch : chunks(new ArrayList<>(projects), 100)) {
                String from = batch.stream().map(this::quote).collect(java.util.stream.Collectors.joining(", "));
                String q = "GO FROM " + from + " OVER BELONGS_TO REVERSELY YIELD id($$) AS job_id";
                ResultSet rs = session.execute(q);
                if (!rs.isSucceeded()) {
                    log.warn("查询子系统作业失败: {}", rs.getErrorMessage());
                    continue;
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    String v = str(rs.rowValues(i), "job_id");
                    if (v != null && !v.isEmpty()) {
                        names.add(v);
                    }
                }
            }
        } catch (Exception e) {
            log.error("查询已有作业失败: {}", e.getMessage(), e);
        } finally {
            release(session);
        }
        return names;
    }

    /** 链路 CSV：源作业（上游）+ 目标作业（下游）+ 可选依赖信息。只连接已存在的作业。 */
    public Map<String, Object> importEdges(byte[] content, boolean dryRun) {
        CsvTable table = CsvTable.parse(content);
        checkRowLimit(table);

        int cSource = table.requireColumn("源作业", "上游作业", "source", "from", "上游");
        int cTarget = table.requireColumn("目标作业", "下游作业", "target", "to", "下游");
        int cType = table.findColumn("依赖类型", "dependency_type", "type");
        int cUpFile = table.findColumn("上游文件名称", "上游文件", "upstream_file_name");
        int cRecvFile = table.findColumn("接收文件名称", "接收文件", "received_file_name");

        List<Map<String, Object>> errors = new ArrayList<>();
        List<EdgeRow> edges = new ArrayList<>();
        int total = 0;

        Map<String, String> existing = new HashMap<>();
        Set<String> referenced = new LinkedHashSet<>();
        for (int i = 0; i < table.rows.size(); i++) {
            String[] row = table.rows.get(i);
            total++;
            String src = cell(row, cSource);
            String dst = cell(row, cTarget);
            if (src.isEmpty() || dst.isEmpty()) {
                addError(errors, i + 2, "源作业或目标作业为空");
                continue;
            }
            if (src.equals(dst)) {
                addError(errors, i + 2, "源作业与目标作业相同：" + src);
                continue;
            }
            referenced.add(src);
            referenced.add(dst);

            EdgeRow er = new EdgeRow();
            er.source = src;
            er.target = dst;
            String type = cell(row, cType).toUpperCase(Locale.ROOT);
            er.dependencyType = type.isEmpty() ? "INTERNAL" : type;
            if (!"INTERNAL".equals(er.dependencyType) && !"EXTERNAL".equals(er.dependencyType)) {
                addError(errors, i + 2, "依赖类型只能是 INTERNAL / EXTERNAL，实际：" + er.dependencyType);
                continue;
            }
            er.upstreamFile = cell(row, cUpFile);
            er.receivedFile = cell(row, cRecvFile);
            edges.add(er);
        }

        if (!referenced.isEmpty()) {
            existing = lookupExistingJobs(referenced);
        }

        List<EdgeRow> valid = new ArrayList<>();
        for (EdgeRow er : edges) {
            if (!existing.containsKey(er.source)) {
                addError(errors, 0, "上游作业不存在：" + er.source + "（请先用「作业与链路」导入该作业）");
                continue;
            }
            if (!existing.containsKey(er.target)) {
                addError(errors, 0, "下游作业不存在：" + er.target);
                continue;
            }
            valid.add(er);
        }

        Map<String, Object> result = baseResult("edges", dryRun, table, total, valid.size(), errors);
        result.put("preview", previewEdges(valid, 20));

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("edges", valid.size());
        stats.put("external", valid.stream().filter(e -> "EXTERNAL".equals(e.dependencyType)).count());
        result.put("stats", stats);

        if (!dryRun) {
            result.put("write", writeEdges(valid));
        }
        return result;
    }

    // ============================================================ 文件节点

    /**
     * 文件 CSV：文件名 + 可选中文名 / 子系统 / 类型 / 分类 / 描述，
     * 以及可选的「方向 + 关联作业」用来同时建立 INPUT_FILE / OUTPUT_FILE 边。
     *
     * <p>方向取 input（文件→作业，输入文件）或 output（作业→文件，输出文件）。
     * 同一个文件出现多行时，文件节点按名字去重（最后一行为准），每一行都可以贡献一条边。
     */
    public Map<String, Object> importFiles(byte[] content, boolean dryRun) {
        CsvTable table = CsvTable.parse(content);
        checkRowLimit(table);

        int cName = table.requireColumn("文件名", "文件名称", "file_name", "filename");
        int cCn = table.findColumn("中文名称", "中文名", "file_name_cn", "name_cn");
        int cProject = table.findColumn("子系统名称", "工程名称", "project_name", "子系统");
        int cType = table.findColumn("文件类型", "file_type", "类型");
        int cCategory = table.findColumn("文件分类", "file_category", "分类");
        int cDirection = table.findColumn("方向", "direction", "关系类型");
        int cJob = table.findColumn("关联作业", "作业名称", "job_name", "job");
        int cDesc = table.findColumn("描述", "description", "说明");

        List<Map<String, Object>> errors = new ArrayList<>();
        Map<String, FileRow> files = new LinkedHashMap<>();
        List<FileLink> links = new ArrayList<>();
        Set<String> jobNames = new LinkedHashSet<>();
        int total = 0;

        for (int i = 0; i < table.rows.size(); i++) {
            int line = i + 2;
            String[] row = table.rows.get(i);
            total++;

            String name = cell(row, cName);
            if (name.isEmpty()) {
                addError(errors, line, "文件名为空");
                continue;
            }
            if (name.length() > 255) {
                addError(errors, line, "文件名超过 255 字符（VID 上限）");
                continue;
            }

            String direction = normalizeDirection(cell(row, cDirection));
            String job = cell(row, cJob);
            if (direction == null) {
                addError(errors, line, "方向只能是 input / output（或 输入 / 输出），实际：" + cell(row, cDirection));
            } else if (!direction.isEmpty() && job.isEmpty()) {
                addError(errors, line, "填了方向就要填关联作业");
            } else if (direction.isEmpty() && !job.isEmpty()) {
                addError(errors, line, "填了关联作业就要填方向（input / output）");
            } else if (!direction.isEmpty()) {
                links.add(new FileLink(name, job, direction));
                jobNames.add(job);
            }

            FileRow fr = new FileRow();
            fr.fileName = name;
            fr.fileNameCn = cell(row, cCn);
            fr.projectName = cell(row, cProject);
            fr.fileType = cell(row, cType);
            if (fr.fileType.isEmpty()) {
                fr.fileType = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "csv";
            }
            fr.fileCategory = cell(row, cCategory);
            fr.description = cell(row, cDesc);
            files.put(name, fr);
        }

        // 关联作业必须已存在，否则跳过这条边（文件节点本身仍然导入）
        Map<String, String> existingJobs = jobNames.isEmpty()
                ? Collections.emptyMap() : lookupExistingJobs(jobNames);
        List<FileLink> validLinks = new ArrayList<>();
        for (FileLink l : links) {
            if (!existingJobs.containsKey(l.jobName)) {
                addError(errors, 0, "关联作业不存在：" + l.jobName + "（先导入作业与链路，或去掉这一行的方向）");
                continue;
            }
            validLinks.add(l);
        }

        Map<String, Object> result = baseResult("files", dryRun, table, total, files.size(), errors);
        result.put("preview", previewFiles(files.values(), validLinks, 20));

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("files", files.size());
        stats.put("inputLinks", validLinks.stream().filter(l -> "input".equals(l.direction)).count());
        stats.put("outputLinks", validLinks.stream().filter(l -> "output".equals(l.direction)).count());
        result.put("stats", stats);

        if (!dryRun) {
            result.put("write", writeFiles(files.values(), validLinks));
        }
        return result;
    }

    // ============================================================ 异常记录

    /** 异常记录 CSV：作业名称、报错时间、报错类型、处理方式。图库 job_error + sqlite 双写。 */
    public Map<String, Object> importErrors(byte[] content, boolean dryRun) {
        CsvTable table = CsvTable.parse(content);
        checkRowLimit(table);

        int cJob = table.requireColumn("作业名称", "job_name", "jobname", "作业名");
        int cTime = table.requireColumn("报错时间", "error_time", "time", "时间");
        int cType = table.findColumn("报错类型", "error_type", "type", "报错分类");
        int cSolution = table.findColumn("处理方式", "solution", "处置方式", "处置方案");

        List<Map<String, Object>> errors = new ArrayList<>();
        Map<String, ErrorRow> records = new LinkedHashMap<>();
        Set<String> jobNames = new LinkedHashSet<>();
        int total = 0;

        for (int i = 0; i < table.rows.size(); i++) {
            int line = i + 2;
            String[] row = table.rows.get(i);
            total++;

            String job = cell(row, cJob);
            if (job.isEmpty()) {
                addError(errors, line, "作业名称为空");
                continue;
            }
            String time = normalizeTime(cell(row, cTime));
            if (time == null) {
                addError(errors, line, "报错时间格式不对，应为 yyyy-MM-dd HH:mm:ss（或 yyyy-MM-dd）：" + cell(row, cTime));
                continue;
            }

            ErrorRow er = new ErrorRow();
            er.jobName = job;
            er.errorTime = time;
            er.errorType = cell(row, cType);
            er.solution = cell(row, cSolution);
            if (er.errorType.isEmpty()) {
                addError(errors, line, "报错类型为空（仍会导入，建议补上）");
            }
            // VID = 作业名#报错时间，天然幂等：同一条重复导入只会覆盖
            records.put(job + "#" + time, er);
            jobNames.add(job);
        }

        Map<String, String> projectByJob = jobNames.isEmpty() ? Collections.emptyMap() : lookupExistingJobs(jobNames);
        for (ErrorRow er : records.values()) {
            er.projectName = projectByJob.getOrDefault(er.jobName, "");
        }

        Map<String, Object> result = baseResult("errors", dryRun, table, total, records.size(), errors);
        result.put("preview", previewErrors(records.values(), 20));

        long unknown = records.values().stream().filter(e -> e.projectName.isEmpty()).count();
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("records", records.size());
        stats.put("jobs", jobNames.size());
        stats.put("unknownProject", unknown);
        result.put("stats", stats);

        if (!dryRun) {
            result.put("write", writeErrors(records.values()));
        }
        return result;
    }

    // ============================================================ 写图库

    private Map<String, Object> writeJobs(Map<String, JobRow> jobs, Set<String> projects,
                                          boolean sync, List<String> toDelete) {
        long start = System.currentTimeMillis();
        Map<String, Object> out = new LinkedHashMap<>();
        int vertexOk = 0;
        int edgeOk = 0;
        int failed = 0;
        int deleted = 0;
        int removedEdges = 0;

        Session session = null;
        try {
            session = openSession();

            // 0) 同步模式：先删掉表里已经没有的作业（WITH EDGE 才会连带删除其边）
            if (sync && !toDelete.isEmpty()) {
                for (List<String> batch : chunks(toDelete, WRITE_BATCH)) {
                    StringBuilder q = new StringBuilder("DELETE VERTEX ");
                    for (int i = 0; i < batch.size(); i++) {
                        if (i > 0) q.append(", ");
                        q.append(quote(batch.get(i)));
                    }
                    q.append(" WITH EDGE");
                    if (exec(session, q.toString())) {
                        deleted += batch.size();
                    } else {
                        failed += batch.size();
                    }
                }
                log.info("同步模式：已删除 {} 个表中不存在的作业", deleted);
            }

            // 1) 工程节点：只补建缺失的，避免把已有的 application_system 冲掉
            Set<String> existingProjects = new HashSet<>();
            ResultSet pr = session.execute("LOOKUP ON project YIELD id(vertex) AS p");
            if (pr.isSucceeded()) {
                for (int i = 0; i < pr.rowsSize(); i++) {
                    String p = str(pr.rowValues(i), "p");
                    if (p != null && !p.isEmpty()) {
                        existingProjects.add(p);
                    }
                }
            }
            List<String> newProjects = new ArrayList<>();
            for (String p : projects) {
                if (!existingProjects.contains(p)) {
                    newProjects.add(p);
                }
            }
            for (List<String> batch : chunks(newProjects, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("INSERT VERTEX project(project_name, application_system) VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    String p = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(p)).append(":(").append(quote(p)).append(", \"\")");
                }
                if (!exec(session, q.toString())) failed++;
            }

            // 2) 作业节点（中文名和调度表扩展列都是后加属性，老库先补一下）
            boolean withCn = ensureTagProperty(session, "job", "job_name_cn");
            boolean altered = !withCn;
            boolean withExt = withCn
                    && ensureTagProperty(session, "job", "main_job_name")
                    && ensureTagProperty(session, "job", "is_first_node")
                    && ensureTagProperty(session, "job", "alert_contact")
                    && ensureTagProperty(session, "job", "report_date");
            if (altered || withExt != withCn) {
                // Nebula 的 ALTER TAG 是异步生效的，紧接着 INSERT 会报 Unknown column
                log.info("job 标签刚补过属性，等待 schema 生效 2 秒");
                sleepQuietly(2000);
            }
            List<JobRow> all = new ArrayList<>(jobs.values());
            for (List<JobRow> batch : chunks(all, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("INSERT VERTEX job(");
                if (withExt) {
                    q.append("job_name, job_name_cn, main_job_name, is_first_node, alert_contact, report_date, ")
                            .append("project_name, script_name, script_id) VALUES ");
                } else if (withCn) {
                    q.append("job_name, job_name_cn, project_name, script_name, script_id) VALUES ");
                } else {
                    q.append("job_name, project_name, script_name, script_id) VALUES ");
                }
                for (int i = 0; i < batch.size(); i++) {
                    JobRow j = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(j.jobName)).append(":(").append(quote(j.jobName)).append(", ");
                    if (withExt) {
                        q.append(quote(j.jobNameCn)).append(", ")
                                .append(quote(j.mainJobName)).append(", ")
                                .append(quote(j.isFirstNode)).append(", ")
                                .append(quote(j.alertContact)).append(", ")
                                .append(quote(j.reportDate)).append(", ");
                    } else if (withCn) {
                        q.append(quote(j.jobNameCn)).append(", ");
                    }
                    q.append(quote(j.projectName)).append(", ")
                            .append(quote(j.scriptName)).append(", ")
                            .append(quote(j.scriptId)).append(")");
                }
                if (!exec(session, q.toString())) {
                    // 空间刚重建时 schema 可能还在同步，等 2 秒重试一次
                    log.info("批量写入失败（schema 可能还在同步），2 秒后重试一次");
                    sleepQuietly(2000);
                    if (exec(session, q.toString())) {
                        vertexOk += batch.size();
                    } else {
                        failed += batch.size();
                    }
                } else {
                    vertexOk += batch.size();
                }
            }

            // 3) 归属边
            for (List<JobRow> batch : chunks(all, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("INSERT EDGE BELONGS_TO() VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    JobRow j = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(j.jobName)).append("->").append(quote(j.projectName)).append(":()");
                }
                if (!exec(session, q.toString())) failed++;
            }

            // 4) 同步模式：先删掉本文件交集的旧出边，再按下表重建（防止父作业被删后留下脏边）
            if (sync) {
                removedEdges = deleteOutgoingDependencies(session, all);
            }

            // 5) 依赖边：上游不存在时不静默丢弃，记进 failed 并说明
            List<String> upstreams = new ArrayList<>();
            for (JobRow j : all) {
                for (String u : j.upstream) {
                    if (!jobs.containsKey(u)) {
                        upstreams.add(u);
                    }
                }
            }
            Set<String> existUpstream = upstreams.isEmpty()
                    ? Collections.emptySet() : lookupExistingJobs(new HashSet<>(upstreams)).keySet();

            List<String[]> edges = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            for (JobRow j : all) {
                for (String u : j.upstream) {
                    if (jobs.containsKey(u) || existUpstream.contains(u)) {
                        edges.add(new String[]{u, j.jobName, "INTERNAL", "", ""});
                    } else if (!missing.contains(u)) {
                        missing.add(u);
                    }
                }
            }
            for (List<String[]> batch : chunks(edges, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder(
                        "INSERT EDGE DEPENDS_ON_JOB(dependency_type, upstream_file_name, received_file_name) VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    String[] e = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(e[0])).append("->").append(quote(e[1])).append(":(\"")
                            .append(e[2]).append("\", \"\", \"\")");
                }
                if (exec(session, q.toString())) {
                    edgeOk += batch.size();
                } else {
                    failed += batch.size();
                }
            }

            out.put("projectsCreated", newProjects.size());
            out.put("deletedVertices", deleted);
            out.put("removedEdges", removedEdges);
            out.put("vertices", vertexOk);
            out.put("belongsTo", all.size());
            out.put("dependencies", edgeOk);
            out.put("missingUpstream", missing);
            out.put("failed", failed);
        } catch (Exception e) {
            log.error("导入作业失败: {}", e.getMessage(), e);
            out.put("error", e.getMessage());
        } finally {
            release(session);
        }

        out.put("durationMs", System.currentTimeMillis() - start);
        return out;
    }

    private Map<String, Object> writeFiles(Collection<FileRow> files, List<FileLink> links) {
        long start = System.currentTimeMillis();
        Map<String, Object> out = new LinkedHashMap<>();
        int vertexOk = 0;
        int inputOk = 0;
        int outputOk = 0;
        int failed = 0;

        Session session = null;
        try {
            session = openSession();
            boolean withCn = ensureTagProperty(session, "file", "file_name_cn");

            // 1) 文件节点
            List<FileRow> all = new ArrayList<>(files);
            for (List<FileRow> batch : chunks(all, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder(withCn
                        ? "INSERT VERTEX file(file_name, file_name_cn, file_type, file_category, description, project_name) VALUES "
                        : "INSERT VERTEX file(file_name, file_type, file_category, description, project_name) VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    FileRow f = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(f.fileName)).append(":(").append(quote(f.fileName)).append(", ");
                    if (withCn) q.append(quote(f.fileNameCn)).append(", ");
                    q.append(quote(f.fileType)).append(", ")
                            .append(quote(f.fileCategory)).append(", ")
                            .append(quote(f.description)).append(", ")
                            .append(quote(f.projectName)).append(")");
                }
                if (!exec(session, q.toString())) {
                    // 空间刚重建时 schema 可能还在同步，等 2 秒重试一次
                    log.info("批量写入失败（schema 可能还在同步），2 秒后重试一次");
                    sleepQuietly(2000);
                    if (exec(session, q.toString())) {
                        vertexOk += batch.size();
                    } else {
                        failed += batch.size();
                    }
                } else {
                    vertexOk += batch.size();
                }
            }

            // 2) 输入文件边：file -> job
            List<FileLink> ins = links.stream().filter(l -> "input".equals(l.direction)).toList();
            for (List<FileLink> batch : chunks(ins, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("INSERT EDGE INPUT_FILE() VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    FileLink l = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(l.fileName)).append("->").append(quote(l.jobName)).append(":()");
                }
                if (exec(session, q.toString())) {
                    inputOk += batch.size();
                } else {
                    failed += batch.size();
                }
            }

            // 3) 输出文件边：job -> file
            List<FileLink> outs = links.stream().filter(l -> "output".equals(l.direction)).toList();
            for (List<FileLink> batch : chunks(outs, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("INSERT EDGE OUTPUT_FILE() VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    FileLink l = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(l.jobName)).append("->").append(quote(l.fileName)).append(":()");
                }
                if (exec(session, q.toString())) {
                    outputOk += batch.size();
                } else {
                    failed += batch.size();
                }
            }

            out.put("vertices", vertexOk);
            out.put("inputEdges", inputOk);
            out.put("outputEdges", outputOk);
            out.put("failed", failed);
        } catch (Exception e) {
            log.error("导入文件失败: {}", e.getMessage(), e);
            out.put("error", e.getMessage());
        } finally {
            release(session);
        }

        out.put("durationMs", System.currentTimeMillis() - start);
        return out;
    }

    private Map<String, Object> writeEdges(List<EdgeRow> edges) {
        long start = System.currentTimeMillis();
        Map<String, Object> out = new LinkedHashMap<>();
        int ok = 0;
        int failed = 0;
        Session session = null;
        try {
            session = openSession();
            for (List<EdgeRow> batch : chunks(edges, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder(
                        "INSERT EDGE DEPENDS_ON_JOB(dependency_type, upstream_file_name, received_file_name) VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    EdgeRow e = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(e.source)).append("->").append(quote(e.target)).append(":(")
                            .append(quote(e.dependencyType)).append(", ")
                            .append(quote(e.upstreamFile)).append(", ")
                            .append(quote(e.receivedFile)).append(")");
                }
                if (exec(session, q.toString())) {
                    ok += batch.size();
                } else {
                    failed += batch.size();
                }
            }
            out.put("edges", ok);
            out.put("failed", failed);
        } catch (Exception e) {
            log.error("导入链路失败: {}", e.getMessage(), e);
            out.put("error", e.getMessage());
        } finally {
            release(session);
        }
        out.put("durationMs", System.currentTimeMillis() - start);
        return out;
    }

    private Map<String, Object> writeErrors(Collection<ErrorRow> records) {
        long start = System.currentTimeMillis();
        Map<String, Object> out = new LinkedHashMap<>();
        int nebulaOk = 0;
        int sqliteOk = 0;

        Session session = null;
        try {
            session = openSession();
            for (List<ErrorRow> batch : chunks(new ArrayList<>(records), WRITE_BATCH)) {
                StringBuilder q = new StringBuilder(
                        "INSERT VERTEX job_error(job_name, error_time, error_type, solution) VALUES ");
                for (int i = 0; i < batch.size(); i++) {
                    ErrorRow r = batch.get(i);
                    if (i > 0) q.append(", ");
                    q.append(quote(r.jobName + "#" + r.errorTime)).append(":(")
                            .append(quote(r.jobName)).append(", ")
                            .append(quote(r.errorTime)).append(", ")
                            .append(quote(r.errorType)).append(", ")
                            .append(quote(r.solution)).append(")");
                }
                if (exec(session, q.toString())) {
                    nebulaOk += batch.size();
                }
            }
            out.put("nebula", nebulaOk);
        } catch (Exception e) {
            log.warn("异常记录写图库失败（sqlite 仍会写）: {}", e.getMessage());
            out.put("nebulaError", e.getMessage());
        } finally {
            release(session);
        }

        try {
            sqliteOk = writeErrorsToSqlite(new ArrayList<>(records));
            out.put("sqlite", sqliteOk);
        } catch (Exception e) {
            log.error("异常记录写 sqlite 失败: {}", e.getMessage(), e);
            out.put("sqliteError", e.getMessage());
        }

        out.put("durationMs", System.currentTimeMillis() - start);
        return out;
    }

    private int writeErrorsToSqlite(List<ErrorRow> records) throws Exception {
        if (records.isEmpty()) {
            return 0;
        }
        String url = "jdbc:sqlite:" + jobErrorDb;
        String now = LocalDateTime.now().format(TS);
        try (Connection conn = DriverManager.getConnection(url)) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE IF NOT EXISTS job_error ("
                        + "vid TEXT PRIMARY KEY, job_name TEXT NOT NULL, project_name TEXT,"
                        + "error_time TEXT NOT NULL, error_type TEXT, solution TEXT, imported_at TEXT NOT NULL)");
                st.execute("CREATE INDEX IF NOT EXISTS job_error_name_index ON job_error(job_name)");
                st.execute("CREATE INDEX IF NOT EXISTS job_error_project_index ON job_error(project_name)");
            }
            String sql = "INSERT OR REPLACE INTO job_error"
                    + "(vid, job_name, project_name, error_time, error_type, solution, imported_at)"
                    + " VALUES(?,?,?,?,?,?,?)";
            conn.setAutoCommit(false);
            int n = 0;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (ErrorRow r : records) {
                    ps.setString(1, r.jobName + "#" + r.errorTime);
                    ps.setString(2, r.jobName);
                    ps.setString(3, r.projectName);
                    ps.setString(4, r.errorTime);
                    ps.setString(5, r.errorType);
                    ps.setString(6, r.solution);
                    ps.setString(7, now);
                    ps.addBatch();
                    n++;
                }
                ps.executeBatch();
                conn.commit();
            }
            return n;
        }
    }

    // ============================================================ 查已有作业

    /** input/output/输入/输出 → input|output；空值返回空串；非法返回 null。 */
    private String normalizeDirection(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "input", "in", "输入", "输入文件", "in_file" -> "input";
            case "output", "out", "输出", "输出文件", "out_file" -> "output";
            default -> null;
        };
    }

    private List<Map<String, Object>> previewFiles(Collection<FileRow> files, List<FileLink> links, int limit) {
        Map<String, List<String>> linkText = new LinkedHashMap<>();
        for (FileLink l : links) {
            String dir = "input".equals(l.direction) ? "输入" : "输出";
            linkText.computeIfAbsent(l.fileName, k -> new ArrayList<>()).add(dir + "·" + l.jobName);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (FileRow f : files) {
            if (out.size() >= limit) break;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("文件名", f.fileName);
            m.put("中文名称", f.fileNameCn);
            m.put("子系统名称", f.projectName);
            m.put("文件类型", f.fileType);
            m.put("文件分类", f.fileCategory);
            m.put("关联关系", String.join("；", linkText.getOrDefault(f.fileName, List.of())));
            m.put("描述", f.description);
            out.add(m);
        }
        return out;
    }

    /**
     * 确保 tag 上有某个属性：DESCRIBE TAG 查不到就 ALTER 补上；补不上就返回 false，
     * 调用方退化到不含该属性的写入，避免整个导入失败。
     */
    private boolean ensureTagProperty(Session session, String tag, String property) {
        try {
            ResultSet desc = session.execute("DESCRIBE TAG " + tag);
            if (desc.isSucceeded()) {
                for (int i = 0; i < desc.rowsSize(); i++) {
                    String field = str(desc.rowValues(i), "Field");
                    if (property.equals(field)) {
                        return true;
                    }
                }
            }
            ResultSet alter = session.execute("ALTER TAG " + tag + " ADD (" + property + " string)");
            if (!alter.isSucceeded()) {
                log.warn("补属性失败 {}.{}: {}", tag, property, alter.getErrorMessage());
                return false;
            }
            log.info("已为 {} 补上属性 {}", tag, property);
            return true;
        } catch (Exception e) {
            log.warn("检查属性异常 {}.{}: {}", tag, property, e.getMessage());
            return false;
        }
    }

    /** 批量查作业是否存在，顺带拿到 project_name（异常记录要回填子系统）。 */
    private Map<String, String> lookupExistingJobs(Collection<String> names) {
        Map<String, String> found = new HashMap<>();
        if (names == null || names.isEmpty()) {
            return found;
        }
        Session session = null;
        try {
            session = openSession();
            List<String> list = new ArrayList<>(names);
            for (List<String> batch : chunks(list, WRITE_BATCH)) {
                StringBuilder in = new StringBuilder();
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) in.append(", ");
                    in.append(quote(batch.get(i)));
                }
                String q = "LOOKUP ON job WHERE job.job_name IN [" + in + "] YIELD "
                        + "job.job_name AS n, job.project_name AS p";
                ResultSet rs = session.execute(q);
                if (!rs.isSucceeded()) {
                    log.warn("查询已有作业失败: {}", rs.getErrorMessage());
                    continue;
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    String n = str(rs.rowValues(i), "n");
                    if (n != null && !n.isEmpty()) {
                        found.put(n, str(rs.rowValues(i), "p"));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("查询已有作业异常: {}", e.getMessage());
        } finally {
            release(session);
        }
        return found;
    }

    // ============================================================ 通用

    private Session openSession() throws Exception {
        Session session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
        if (session == null) {
            throw new IllegalStateException("无法获取 NebulaGraph 会话");
        }
        ResultSet rs = session.execute("USE " + nebulaConfig.getSpace());
        if (!rs.isSucceeded()) {
            session.release();
            throw new IllegalStateException("使用图空间失败: " + rs.getErrorMessage());
        }
        return session;
    }

    private void release(Session session) {
        if (session != null) {
            try {
                session.release();
            } catch (Exception ignored) {
                // 忽略释放异常
            }
        }
    }

    /** 行数上限校验（上限可由 IMPORT_MAX_ROWS 调整） */
    private void checkRowLimit(CsvTable table) {
        if (table.rows.size() > maxRows) {
            throw new ImportException("单次最多导入 " + maxRows + " 行，当前 " + table.rows.size()
                    + " 行，请拆分文件，或调整 IMPORT_MAX_ROWS");
        }
    }

    /** 当前行数上限，供 /api/admin/import/info 展示 */
    public int getMaxRows() {
        return maxRows;
    }

    /**
     * 删除这些作业现有的 DEPENDS_ON_JOB 出边。
     * 同步模式下先清空再按新表重建，避免「父作业被删掉但旧边还在」。
     */
    private int deleteOutgoingDependencies(Session session, List<JobRow> jobs) {
        int removed = 0;
        try {
            List<String> names = new ArrayList<>();
            for (JobRow j : jobs) {
                names.add(j.jobName);
            }
            List<String[]> pairs = new ArrayList<>();
            for (List<String> batch : chunks(names, 500)) {
                StringBuilder from = new StringBuilder();
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) from.append(", ");
                    from.append(quote(batch.get(i)));
                }
                ResultSet rs = session.execute("GO FROM " + from + " OVER DEPENDS_ON_JOB"
                        + " YIELD src(edge) AS s, dst(edge) AS d");
                if (!rs.isSucceeded()) {
                    log.warn("查询旧依赖边失败: {}", rs.getErrorMessage());
                    continue;
                }
                for (int i = 0; i < rs.rowsSize(); i++) {
                    String s = str(rs.rowValues(i), "s");
                    String d = str(rs.rowValues(i), "d");
                    if (s != null && d != null) {
                        pairs.add(new String[]{s, d});
                    }
                }
            }
            for (List<String[]> batch : chunks(pairs, WRITE_BATCH)) {
                StringBuilder q = new StringBuilder("DELETE EDGE DEPENDS_ON_JOB ");
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) q.append(", ");
                    q.append(quote(batch.get(i)[0])).append("->").append(quote(batch.get(i)[1]));
                }
                if (exec(session, q.toString())) {
                    removed += batch.size();
                }
            }
            log.info("同步模式：清理旧依赖边 {} 条", removed);
        } catch (Exception e) {
            log.warn("清理旧依赖边失败: {}", e.getMessage());
        }
        return removed;
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean exec(Session session, String query) throws Exception {
        ResultSet rs = session.execute(query);
        if (!rs.isSucceeded()) {
            log.warn("nGQL 执行失败: {} | {}", rs.getErrorMessage(), abbreviate(query));
            return false;
        }
        return true;
    }

    private String abbreviate(String q) {
        return q.length() <= 160 ? q : q.substring(0, 160) + "...";
    }

    private String quote(String s) {
        if (s == null) {
            return "\"\"";
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private String str(ResultSet.Record record, String field) {
        try {
            ValueWrapper v = record.get(field);
            if (v == null || v.isNull()) {
                return "";
            }
            return v.isString() ? v.asString() : v.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static <T> List<List<T>> chunks(List<T> list, int size) {
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            out.add(list.subList(i, Math.min(i + size, list.size())));
        }
        return out;
    }

    private String cell(String[] row, int index) {
        if (index < 0 || index >= row.length || row[index] == null) {
            return "";
        }
        return row[index].trim();
    }

    /** yyyy-MM-dd HH:mm:ss 原样返回；只给日期时补 00:00:00；其它返回 null。 */
    private String normalizeTime(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String s = raw.trim().replace('T', ' ');
        if (DATE_ONLY.matcher(s).matches()) {
            return s + " 00:00:00";
        }
        if (s.length() == 16) {
            s = s + ":00";
        }
        try {
            LocalDateTime.parse(s, TS);
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private void addError(List<Map<String, Object>> errors, int line, String message) {
        if (errors.size() >= MAX_ERRORS) {
            return;
        }
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("line", line);
        e.put("message", message);
        errors.add(e);
    }

    private Map<String, Object> baseResult(String type, boolean dryRun, CsvTable table,
                                           int total, int valid, List<Map<String, Object>> errors) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", type);
        result.put("dryRun", dryRun);
        result.put("header", table.header);
        result.put("totalRows", total);
        result.put("validRows", valid);
        result.put("errorCount", errors.size());
        result.put("errors", errors);
        return result;
    }

    private List<Map<String, Object>> previewJobs(Collection<JobRow> rows, int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JobRow j : rows) {
            if (out.size() >= limit) break;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("作业名称", j.jobName);
            m.put("中文名称", j.jobNameCn);
            m.put("主作业名", j.mainJobName);
            m.put("是否首节点", j.isFirstNode);
            m.put("告警联系人", j.alertContact);
            m.put("报表日期", j.reportDate);
            m.put("子系统名称", j.projectName);
            m.put("脚本名称", j.scriptName);
            m.put("依赖作业", String.join(" ", j.upstream));
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> previewEdges(Collection<EdgeRow> rows, int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (EdgeRow e : rows) {
            if (out.size() >= limit) break;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("源作业", e.source);
            m.put("目标作业", e.target);
            m.put("依赖类型", e.dependencyType);
            m.put("上游文件名称", e.upstreamFile);
            m.put("接收文件名称", e.receivedFile);
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> previewErrors(Collection<ErrorRow> rows, int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ErrorRow r : rows) {
            if (out.size() >= limit) break;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("作业名称", r.jobName);
            m.put("报错时间", r.errorTime);
            m.put("报错类型", r.errorType);
            m.put("处理方式", r.solution);
            m.put("所属子系统", r.projectName.isEmpty() ? "（未命中，显示为未知子系统）" : r.projectName);
            out.add(m);
        }
        return out;
    }

    // ============================================================ 内部结构

    private static final class JobRow {
        String jobName;
        String jobNameCn = "";
        String mainJobName = "";
        String isFirstNode = "";
        String alertContact = "";
        String reportDate = "";
        String projectName;
        String scriptName;
        String scriptId;
        List<String> upstream = new ArrayList<>();
    }

    private static final class EdgeRow {
        String source;
        String target;
        String dependencyType;
        String upstreamFile;
        String receivedFile;
    }

    private static final class FileRow {
        String fileName;
        String fileNameCn = "";
        String projectName = "";
        String fileType = "";
        String fileCategory = "";
        String description = "";
    }

    private static final class FileLink {
        final String fileName;
        final String jobName;
        final String direction;

        FileLink(String fileName, String jobName, String direction) {
            this.fileName = fileName;
            this.jobName = jobName;
            this.direction = direction;
        }
    }

    private static final class ErrorRow {
        String jobName;
        String projectName = "";
        String errorTime;
        String errorType;
        String solution;
    }

    /** 极简 CSV：逗号分隔、双引号转义、支持字段内换行，表头大小写/空格不敏感。 */
    static final class CsvTable {
        List<String> header = new ArrayList<>();
        List<String[]> rows = new ArrayList<>();

        static CsvTable parse(byte[] content) {
            if (content == null || content.length == 0) {
                throw new ImportException("文件为空");
            }
            // xlsx 是 zip（PK\x03\x04），xls 是 OLE（D0 CF 11 E0）：接口只收 CSV
            if (content.length > 4
                    && ((content[0] == 'P' && content[1] == 'K')
                        || ((content[0] & 0xFF) == 0xD0 && (content[1] & 0xFF) == 0xCF
                            && (content[2] & 0xFF) == 0x11 && (content[3] & 0xFF) == 0xE0))) {
                throw new ImportException("这是 Excel 文件：请在后台管理界面直接上传 .xlsx（界面会自动转换），接口只接受 .csv");
            }
            String text = decode(content);
            List<List<String>> all = new ArrayList<>();
            List<String> fields = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean inQuotes = false;

            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (inQuotes) {
                    if (c == '"') {
                        if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                            cur.append('"');
                            i++;
                        } else {
                            inQuotes = false;
                        }
                    } else {
                        cur.append(c);
                    }
                } else if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    fields.add(cur.toString());
                    cur.setLength(0);
                } else if (c == '\n') {
                    fields.add(cur.toString());
                    cur.setLength(0);
                    all.add(new ArrayList<>(fields));
                    fields.clear();
                } else if (c == '\r') {
                    // 忽略 CRLF 的 \r
                } else {
                    cur.append(c);
                }
            }
            if (cur.length() > 0 || !fields.isEmpty()) {
                fields.add(cur.toString());
                all.add(new ArrayList<>(fields));
            }
            if (all.isEmpty()) {
                throw new ImportException("文件里没有可解析的内容");
            }

            CsvTable table = new CsvTable();
            List<String> head = all.get(0);
            for (int i = 0; i < head.size(); i++) {
                table.header.add(cleanHeader(head.get(i)));
            }
            for (int r = 1; r < all.size(); r++) {
                List<String> row = all.get(r);
                boolean blank = row.stream().allMatch(v -> v == null || v.trim().isEmpty());
                if (blank) {
                    continue;
                }
                table.rows.add(row.toArray(new String[0]));
            }
            if (table.rows.isEmpty()) {
                throw new ImportException("只有表头，没有数据行");
            }
            return table;
        }

        private static String cleanHeader(String raw) {
            String s = raw == null ? "" : raw.replace("\uFEFF", "").trim();
            return s;
        }

        /** 表头写错/缺列时，直接把"实际读到的表头"回给前端，便于用户改文件。 */
        int requireColumn(String... aliases) {
            int i = findColumn(aliases);
            if (i < 0) {
                throw new ImportException("缺少必需列「" + aliases[0] + "」，文件表头为：" + String.join(" | ", header));
            }
            return i;
        }

        int findColumn(String... aliases) {
            for (int i = 0; i < header.size(); i++) {
                String h = normalizeHeader(header.get(i));
                for (String a : aliases) {
                    if (h.equals(normalizeHeader(a))) {
                        return i;
                    }
                }
            }
            return -1;
        }

        private static String normalizeHeader(String s) {
            return s == null ? "" : s.replace("\uFEFF", "").trim()
                    .toLowerCase(Locale.ROOT).replace(" ", "").replace("　", "");
        }

        private static String decode(byte[] bytes) {
            int offset = 0;
            if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF
                    && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
                offset = 3;
            }
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset))
                        .toString();
            } catch (CharacterCodingException e) {
                // Excel 在中文 Windows 上默认导出 GBK
                return new String(bytes, offset, bytes.length - offset, Charset.forName("GB18030"));
            }
        }
    }

    /** 面向用户的可读错误（Controller 统一转 400）。 */
    public static class ImportException extends RuntimeException {
        public ImportException(String message) {
            super(message);
        }
    }
}
