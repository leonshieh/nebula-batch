package com.nebula.backend.service;

import com.nebula.backend.config.NebulaConfig;
import com.nebula.backend.dto.EdgeRequest;
import com.nebula.backend.dto.NodeRequest;
import com.vesoft.nebula.client.graph.data.ResultSet;
import com.vesoft.nebula.client.graph.data.ValueWrapper;
import com.vesoft.nebula.client.graph.exception.IOErrorException;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import com.vesoft.nebula.client.graph.net.Session;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 链路节点 / 路径维护服务。
 *
 * 全部基于 NebulaGraph 现有 schema（job/project/file 节点，
 * BELONGS_TO/DEPENDS_ON_JOB/INPUT_FILE/OUTPUT_FILE 边）进行增删改查，
 * 不新增标签/边、不修改属性、不新增索引。
 */
@Slf4j
@Service
public class MaintenanceService {

    @Autowired
    private NebulaConfig nebulaConfig;

    @Autowired
    private NebulaPool nebulaPool;

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // 节点类型 -> 属性列表（顺序与建图一致）
    private static final Map<String, List<String>> NODE_PROPS = new LinkedHashMap<>();
    // 节点类型 -> VID 属性名
    private static final Map<String, String> VID_PROP = new LinkedHashMap<>();
    // 边类型 -> 属性列表
    private static final Map<String, List<String>> EDGE_PROPS = new LinkedHashMap<>();
    // 边类型 -> 源节点类型
    private static final Map<String, String> EDGE_SRC_TYPE = new LinkedHashMap<>();
    // 边类型 -> 目标节点类型
    private static final Map<String, String> EDGE_DST_TYPE = new LinkedHashMap<>();

    static {
        NODE_PROPS.put("job", List.of("job_name", "job_name_cn", "main_job_name", "is_first_node",
                "alert_contact", "report_date", "project_name", "script_name", "script_id"));
        NODE_PROPS.put("project", List.of("project_name", "application_system", "created_at"));
        NODE_PROPS.put("file", List.of("file_name", "file_name_cn", "file_type", "file_category", "description", "project_name"));

        VID_PROP.put("job", "job_name");
        VID_PROP.put("project", "project_name");
        VID_PROP.put("file", "file_name");

        EDGE_PROPS.put("BELONGS_TO", List.of("created_at"));
        EDGE_PROPS.put("DEPENDS_ON_JOB", List.of("dependency_type", "upstream_file_name", "received_file_name"));
        EDGE_PROPS.put("INPUT_FILE", List.of("created_at"));
        EDGE_PROPS.put("OUTPUT_FILE", List.of("created_at"));

        EDGE_SRC_TYPE.put("BELONGS_TO", "job");
        EDGE_SRC_TYPE.put("DEPENDS_ON_JOB", "job");
        EDGE_SRC_TYPE.put("INPUT_FILE", "file");
        EDGE_SRC_TYPE.put("OUTPUT_FILE", "job");

        EDGE_DST_TYPE.put("BELONGS_TO", "project");
        EDGE_DST_TYPE.put("DEPENDS_ON_JOB", "job");
        EDGE_DST_TYPE.put("INPUT_FILE", "job");
        EDGE_DST_TYPE.put("OUTPUT_FILE", "file");
    }

    // ---------------- 通用 ----------------

    private Session getSession() {
        Session session;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
        } catch (Exception e) {
            throw new RuntimeException("获取 NebulaGraph 会话失败: " + e.getMessage(), e);
        }
        if (session == null) {
            throw new RuntimeException("无法获取 NebulaGraph 会话");
        }
        executeUseSpace(session);
        return session;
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

    /** nGQL 字符串字面量转义 */
    private String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String strVal(ResultSet.Record record, String field) {
        try {
            ValueWrapper v = record.get(field);
            if (v == null || v.isNull()) return "";
            if (v.isString()) return v.asString();
            return v.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private boolean checkType(String type, Map<String, ?> allowed) {
        return allowed.containsKey(type);
    }

    // ---------------- schema 元数据（供前端动态表单） ----------------

    public Map<String, Object> getSchema() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        NODE_PROPS.forEach((type, props) -> {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("properties", props);
            n.put("vidProperty", VID_PROP.get(type));
            nodes.put(type, n);
        });
        Map<String, Object> edges = new LinkedHashMap<>();
        EDGE_PROPS.forEach((type, props) -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("properties", props);
            e.put("sourceType", EDGE_SRC_TYPE.get(type));
            e.put("targetType", EDGE_DST_TYPE.get(type));
            edges.put(type, e);
        });
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("nodes", nodes);
        schema.put("edges", edges);
        return schema;
    }

    // ---------------- 节点 CRUD ----------------

    public Map<String, Object> listNodes(String type, String project, String keyword, int page, int pageSize) {
        if (!checkType(type, NODE_PROPS)) {
            throw new RuntimeException("未知节点类型: " + type);
        }
        List<String> props = NODE_PROPS.get(type);

        Session session = getSession();
        try {
            // 本版本 MATCH RETURN 属性返回 null（且可能返回失效 VID），改用 LOOKUP 取真实属性。
            // LOOKUP 不支持 SKIP/分页与 count(*)，故取全部后在应用层过滤、排序、分页。
            String cols = "id(vertex) AS vid, " + props.stream()
                    .map(p -> String.format("%s.%s AS %s", type, p, p))
                    .collect(java.util.stream.Collectors.joining(", "));
            ResultSet rs = session.execute(String.format("LOOKUP ON %s YIELD %s", type, cols));

            List<Map<String, Object>> matched = new ArrayList<>();
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record rec = rs.rowValues(i);
                    String vid = strVal(rec, "vid");
                    // 关键字：按 VID 包含匹配
                    if (keyword != null && !keyword.isEmpty() && !vid.contains(keyword)) {
                        continue;
                    }
                    // 工程过滤
                    if (project != null && !project.isEmpty() && props.contains("project_name")) {
                        if (!project.equals(strVal(rec, "project_name"))) {
                            continue;
                        }
                    }
                    Map<String, Object> p = new LinkedHashMap<>();
                    for (String prop : props) {
                        p.put(prop, strVal(rec, prop));
                    }
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("type", type);
                    item.put("vid", vid);
                    item.put("properties", p);
                    matched.add(item);
                }
            }

            // 按 VID 排序后分页
            matched.sort(Comparator.comparing(m -> (String) m.get("vid")));
            int total = matched.size();
            int offset = Math.max(0, (page - 1) * pageSize);
            List<Map<String, Object>> items = matched.stream()
                    .skip(offset).limit(pageSize).collect(java.util.stream.Collectors.toList());

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("items", items);
            resp.put("total", total);
            resp.put("page", page);
            resp.put("pageSize", pageSize);
            return resp;
        } catch (IOErrorException e) {
            throw new RuntimeException("查询节点列表失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> getNode(String type, String vid) {
        if (!checkType(type, NODE_PROPS)) {
            throw new RuntimeException("未知节点类型: " + type);
        }
        List<String> props = NODE_PROPS.get(type);
        Session session = getSession();
        try {
            String cols = props.stream().map(p -> String.format("%s.%s AS %s", type, p, p))
                    .collect(java.util.stream.Collectors.joining(", "));
            String q = String.format("FETCH PROP ON %s \"%s\" YIELD %s", type, esc(vid), cols);
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded() || rs.rowsSize() == 0) {
                return null;
            }
            ResultSet.Record rec = rs.rowValues(0);
            Map<String, Object> p = new LinkedHashMap<>();
            for (String prop : props) {
                p.put(prop, strVal(rec, prop));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", type);
            item.put("vid", vid);
            item.put("properties", p);
            return item;
        } catch (IOErrorException e) {
            throw new RuntimeException("查询节点失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> createNode(NodeRequest req) {
        if (!checkType(req.getType(), NODE_PROPS)) {
            throw new RuntimeException("未知节点类型: " + req.getType());
        }
        if (req.getVid() == null || req.getVid().isEmpty()) {
            throw new RuntimeException("节点标识(vid)不能为空");
        }
        String type = req.getType();
        String vid = req.getVid();
        List<String> props = NODE_PROPS.get(type);
        Map<String, String> p = req.getProperties() == null ? new LinkedHashMap<>() : req.getProperties();

        // 组装属性值（缺失的 created_at 自动补当前时间）
        List<String> vals = new ArrayList<>();
        for (String prop : props) {
            String v = p.getOrDefault(prop, "");
            if (prop.equals("created_at") && (v == null || v.isEmpty())) {
                v = "timestamp(\"" + LocalDateTime.now().format(TS_FMT) + "\")";
            } else {
                v = "\"" + esc(v) + "\"";
            }
            vals.add(v);
        }
        String q = String.format("INSERT VERTEX %s(%s) VALUES \"%s\":(%s)",
                type, String.join(", ", props), esc(vid), String.join(", ", vals));

        Session session = getSession();
        try {
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded()) {
                throw new RuntimeException("新增节点失败: " + rs.getErrorMessage());
            }
            log.info("维护-新增节点: type={}, vid={}", type, vid);
            return result(true, 1, "节点创建成功");
        } catch (IOErrorException e) {
            throw new RuntimeException("新增节点失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> updateNode(String type, String vid, Map<String, String> properties) {
        if (!checkType(type, NODE_PROPS)) {
            throw new RuntimeException("未知节点类型: " + type);
        }
        List<String> props = NODE_PROPS.get(type);
        if (properties == null || properties.isEmpty()) {
            throw new RuntimeException("无需要更新的属性");
        }
        List<String> sets = new ArrayList<>();
        for (String prop : props) {
            if (properties.containsKey(prop)) {
                String v = properties.get(prop);
                if (prop.equals("created_at") && (v == null || v.isEmpty())) {
                    v = "timestamp(\"" + LocalDateTime.now().format(TS_FMT) + "\")";
                } else {
                    v = "\"" + esc(v) + "\"";
                }
                sets.add(String.format("%s.%s = %s", type, prop, v));
            }
        }
        if (sets.isEmpty()) {
            throw new RuntimeException("无有效更新属性");
        }
        // 该版本 UPDATE VERTEX 不支持 YIELD 子句
        String q = String.format("UPDATE VERTEX \"%s\" SET %s",
                esc(vid), String.join(", ", sets));

        Session session = getSession();
        try {
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded()) {
                throw new RuntimeException("更新节点失败: " + rs.getErrorMessage());
            }
            log.info("维护-更新节点: type={}, vid={}", type, vid);
            return result(true, 1, "节点更新成功");
        } catch (IOErrorException e) {
            throw new RuntimeException("更新节点失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> deleteNode(String type, String vid) {
        if (!checkType(type, NODE_PROPS)) {
            throw new RuntimeException("未知节点类型: " + type);
        }
        String q = String.format("DELETE VERTEX \"%s\" WITH EDGE", esc(vid));
        Session session = getSession();
        try {
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded()) {
                throw new RuntimeException("删除节点失败: " + rs.getErrorMessage());
            }
            log.warn("维护-删除节点(级联删边): type={}, vid={}", type, vid);
            return result(true, 1, "节点已删除（关联边已级联删除）");
        } catch (IOErrorException e) {
            throw new RuntimeException("删除节点失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    /** 删除影响预览：统计节点关联的边 */
    public Map<String, Object> getNodeImpact(String type, String vid) {
        if (!checkType(type, NODE_PROPS)) {
            throw new RuntimeException("未知节点类型: " + type);
        }
        Session session = getSession();
        try {
            List<Map<String, Object>> relatedEdges = new ArrayList<>();
            int edgeCount = 0;
            Set<String> relatedNodes = new LinkedHashSet<>();
            for (String edgeType : EDGE_PROPS.keySet()) {
                String q = String.format(
                        "MATCH ()-[e:%s]->() WHERE src(e) == \"%s\" OR dst(e) == \"%s\" " +
                                "RETURN src(e) AS s, dst(e) AS d", edgeType, esc(vid), esc(vid));
                ResultSet rs = session.execute(q);
                if (rs.isSucceeded()) {
                    for (int i = 0; i < rs.rowsSize(); i++) {
                        ResultSet.Record rec = rs.rowValues(i);
                        String s = strVal(rec, "s");
                        String d = strVal(rec, "d");
                        edgeCount++;
                        Map<String, Object> e = new LinkedHashMap<>();
                        e.put("type", edgeType);
                        e.put("source", s);
                        e.put("target", d);
                        relatedEdges.add(e);
                        if (!s.equals(vid)) relatedNodes.add(s);
                        if (!d.equals(vid)) relatedNodes.add(d);
                    }
                }
            }
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("type", type);
            resp.put("vid", vid);
            resp.put("edgeCount", edgeCount);
            resp.put("relatedEdges", relatedEdges);
            resp.put("relatedNodes", new ArrayList<>(relatedNodes));
            resp.put("message", edgeCount > 0
                    ? "删除将级联删除 " + edgeCount + " 条关系，影响 " + relatedNodes.size() + " 个关联节点"
                    : "该节点无关联关系，可安全删除");
            return resp;
        } catch (IOErrorException e) {
            throw new RuntimeException("影响分析失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    /** 候选节点（供路径维护选择起止节点） */
    public List<Map<String, Object>> getNodeOptions(String keyword, String type) {
        Session session = getSession();
        try {
            List<Map<String, Object>> options = new ArrayList<>();
            List<String> types = new ArrayList<>();
            if (type != null && !type.isEmpty() && NODE_PROPS.containsKey(type)) {
                types.add(type);
            } else {
                types.addAll(NODE_PROPS.keySet());
            }
            for (String t : types) {
                // LOOKUP 取真实属性；应用层按 VID 过滤关键字
                String cols = String.format("id(vertex) AS vid, %s.project_name AS project_name", t);
                ResultSet rs = session.execute(String.format("LOOKUP ON %s YIELD %s", t, cols));
                if (rs.isSucceeded()) {
                    for (int i = 0; i < rs.rowsSize(); i++) {
                        ResultSet.Record rec = rs.rowValues(i);
                        String vid = strVal(rec, "vid");
                        if (keyword != null && !keyword.isEmpty() && !vid.contains(keyword)) {
                            continue;
                        }
                        Map<String, Object> o = new LinkedHashMap<>();
                        o.put("type", t);
                        o.put("vid", vid);
                        // 名称即 VID（vidProp 值等于 VID）
                        o.put("name", vid);
                        o.put("projectName", strVal(rec, "project_name"));
                        options.add(o);
                        if (options.size() >= 50) break;
                    }
                }
                if (options.size() >= 50) break;
            }
            return options;
        } catch (IOErrorException e) {
            throw new RuntimeException("查询候选节点失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    // ---------------- 路径（边）CRUD ----------------

    public Map<String, Object> listEdges(String type, String source, String target, int page, int pageSize) {
        if (!checkType(type, EDGE_PROPS)) {
            throw new RuntimeException("未知边类型: " + type);
        }
        List<String> props = EDGE_PROPS.get(type);

        Session session = getSession();
        try {
            // 同节点列表：LOOKUP 返回真实属性，应用层过滤/排序/分页
            String cols = "src(edge) AS source, dst(edge) AS target, " + props.stream()
                    .map(p -> String.format("%s.%s AS %s", type, p, p))
                    .collect(java.util.stream.Collectors.joining(", "));
            ResultSet rs = session.execute(String.format("LOOKUP ON %s YIELD %s", type, cols));

            List<Map<String, Object>> matched = new ArrayList<>();
            if (rs.isSucceeded()) {
                for (int i = 0; i < rs.rowsSize(); i++) {
                    ResultSet.Record rec = rs.rowValues(i);
                    String src = strVal(rec, "source");
                    String dst = strVal(rec, "target");
                    if (source != null && !source.isEmpty() && !src.equals(source)) {
                        continue;
                    }
                    if (target != null && !target.isEmpty() && !dst.equals(target)) {
                        continue;
                    }
                    Map<String, Object> p = new LinkedHashMap<>();
                    for (String prop : props) {
                        p.put(prop, strVal(rec, prop));
                    }
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("type", type);
                    item.put("source", src);
                    item.put("target", dst);
                    item.put("properties", p);
                    matched.add(item);
                }
            }

            matched.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("source"))
                    .thenComparing(m -> (String) m.get("target")));
            int total = matched.size();
            int offset = Math.max(0, (page - 1) * pageSize);
            List<Map<String, Object>> items = matched.stream()
                    .skip(offset).limit(pageSize).collect(java.util.stream.Collectors.toList());

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("items", items);
            resp.put("total", total);
            resp.put("page", page);
            resp.put("pageSize", pageSize);
            return resp;
        } catch (IOErrorException e) {
            throw new RuntimeException("查询路径列表失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> getEdge(String type, String source, String target) {
        if (!checkType(type, EDGE_PROPS)) {
            throw new RuntimeException("未知边类型: " + type);
        }
        List<String> props = EDGE_PROPS.get(type);
        Session session = getSession();
        try {
            String cols = props.stream().map(p -> String.format("%s.%s AS %s", type, p, p))
                    .collect(java.util.stream.Collectors.joining(", "));
            // 该版本 FETCH PROP ON EDGE 语法不支持 EDGE 关键字
            String q = String.format("FETCH PROP ON %s \"%s\"->\"%s\" YIELD %s",
                    type, esc(source), esc(target), cols);
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded() || rs.rowsSize() == 0) {
                return null;
            }
            ResultSet.Record rec = rs.rowValues(0);
            Map<String, Object> p = new LinkedHashMap<>();
            for (String prop : props) {
                p.put(prop, strVal(rec, prop));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", type);
            item.put("source", source);
            item.put("target", target);
            item.put("properties", p);
            return item;
        } catch (IOErrorException e) {
            throw new RuntimeException("查询路径失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> createEdge(EdgeRequest req) {
        if (!checkType(req.getType(), EDGE_PROPS)) {
            throw new RuntimeException("未知边类型: " + req.getType());
        }
        if (req.getSource() == null || req.getSource().isEmpty()
                || req.getTarget() == null || req.getTarget().isEmpty()) {
            throw new RuntimeException("源节点与目标节点不能为空");
        }
        String type = req.getType();
        List<String> props = EDGE_PROPS.get(type);
        Map<String, String> p = req.getProperties() == null ? new LinkedHashMap<>() : req.getProperties();

        List<String> vals = new ArrayList<>();
        for (String prop : props) {
            String v = p.getOrDefault(prop, "");
            if (prop.equals("created_at") && (v == null || v.isEmpty())) {
                v = "timestamp(\"" + LocalDateTime.now().format(TS_FMT) + "\")";
            } else {
                v = "\"" + esc(v) + "\"";
            }
            vals.add(v);
        }
        String q = String.format("INSERT EDGE %s(%s) VALUES \"%s\"->\"%s\":(%s)",
                type, String.join(", ", props), esc(req.getSource()), esc(req.getTarget()),
                String.join(", ", vals));

        Session session = getSession();
        try {
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded()) {
                throw new RuntimeException("新增路径失败: " + rs.getErrorMessage());
            }
            log.info("维护-新增路径: type={}, {}->{}", type, req.getSource(), req.getTarget());
            return result(true, 1, "路径创建成功");
        } catch (IOErrorException e) {
            throw new RuntimeException("新增路径失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> updateEdge(String type, String source, String target, Map<String, String> properties) {
        if (!checkType(type, EDGE_PROPS)) {
            throw new RuntimeException("未知边类型: " + type);
        }
        List<String> props = EDGE_PROPS.get(type);
        if (properties == null || properties.isEmpty()) {
            throw new RuntimeException("无需要更新的属性");
        }

        Session session = getSession();
        try {
            // 读取当前边属性，合并更新值（保留未更新的属性）
            Map<String, String> merged = new LinkedHashMap<>();
            String cols = props.stream().map(p -> String.format("%s.%s", type, p))
                    .collect(java.util.stream.Collectors.joining(", "));
            ResultSet fr = session.execute(String.format("FETCH PROP ON %s \"%s\"->\"%s\" YIELD %s",
                    type, esc(source), esc(target), cols));
            if (fr.isSucceeded() && fr.rowsSize() > 0) {
                ResultSet.Record rec = fr.rowValues(0);
                for (String prop : props) {
                    merged.put(prop, strVal(rec, prop));
                }
            }
            for (String prop : props) {
                if (properties.containsKey(prop)) {
                    merged.put(prop, properties.get(prop));
                }
            }

            // 该版本 UPDATE EDGE 路径语法不支持，用 DELETE + INSERT 实现更新
            ResultSet dr = session.execute(String.format("DELETE EDGE %s \"%s\"->\"%s\"",
                    type, esc(source), esc(target)));
            if (!dr.isSucceeded()) {
                throw new RuntimeException("更新路径-删除失败: " + dr.getErrorMessage());
            }

            List<String> vals = new ArrayList<>();
            for (String prop : props) {
                String v = merged.getOrDefault(prop, "");
                if (prop.equals("created_at") && (v == null || v.isEmpty())) {
                    v = "timestamp(\"" + LocalDateTime.now().format(TS_FMT) + "\")";
                } else {
                    v = "\"" + esc(v) + "\"";
                }
                vals.add(v);
            }
            ResultSet ir = session.execute(String.format("INSERT EDGE %s(%s) VALUES \"%s\"->\"%s\":(%s)",
                    type, String.join(", ", props), esc(source), esc(target), String.join(", ", vals)));
            if (!ir.isSucceeded()) {
                throw new RuntimeException("更新路径-插入失败: " + ir.getErrorMessage());
            }
            log.info("维护-更新路径: type={}, {}->{}", type, source, target);
            return result(true, 1, "路径更新成功");
        } catch (IOErrorException e) {
            throw new RuntimeException("更新路径失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    public Map<String, Object> deleteEdge(String type, String source, String target) {
        if (!checkType(type, EDGE_PROPS)) {
            throw new RuntimeException("未知边类型: " + type);
        }
        String q = String.format("DELETE EDGE %s \"%s\"->\"%s\"", type, esc(source), esc(target));
        Session session = getSession();
        try {
            ResultSet rs = session.execute(q);
            if (!rs.isSucceeded()) {
                throw new RuntimeException("删除路径失败: " + rs.getErrorMessage());
            }
            log.warn("维护-删除路径: type={}, {}->{}", type, source, target);
            return result(true, 1, "路径已删除");
        } catch (IOErrorException e) {
            throw new RuntimeException("删除路径失败: " + e.getMessage(), e);
        } finally {
            close(session);
        }
    }

    // ---------------- 工具 ----------------

    private Map<String, Object> result(boolean success, int affected, String message) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", success);
        r.put("affected", affected);
        r.put("message", message);
        return r;
    }

    private void close(Session session) {
        try {
            if (session != null) session.release();
        } catch (Exception ignored) {
        }
    }
}
