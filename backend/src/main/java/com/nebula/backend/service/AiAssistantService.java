package com.nebula.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nebula.backend.config.AiProperties;
import com.nebula.backend.dto.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * AI 助手：P0 链路解释 + P1 工具调用式对话。
 *
 * 设计要点：
 * 1. 图遍历仍然交给 NebulaService（快且准），模型只负责"选工具 + 讲人话"；
 * 2. 送给模型的数据都做裁剪（路径条数、分页大小），避免 token 爆炸；
 * 3. 提示词里明确禁止编造作业名，并要求所有实体来自工具返回。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiAssistantService {

    private final AiProperties props;
    private final AiClient aiClient;
    private final NebulaService nebulaService;
    private final ErrorStatsService errorStatsService;
    private final ObjectMapper mapper;

    private static final int MAX_PATHS_IN_PROMPT = 15;
    private static final int MAX_NODES_PER_PATH = 8;

    // ------------------------------------------------------------------ P0

    public Map<String, Object> explainTrace(JobTraceRequest request) throws Exception {
        JobTraceResponse trace = nebulaService.traceJobPaths(
                request.getJobName(), request.getProjectName(),
                request.getUpstreamMaxLength(), request.getDownstreamMaxLength());

        String facts = buildTraceFacts(trace);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targetJob", trace.getTargetJob());
        result.put("upstreamPathCount", trace.getUpstreamPathCount());
        result.put("downstreamPathCount", trace.getDownstreamPathCount());
        result.put("facts", facts);
        result.put("mock", props.isMock());

        if (props.isMock()) {
            result.put("explanation", mockExplanation(trace));
            return result;
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(msg("system", EXPLAIN_SYSTEM_PROMPT));
        messages.add(msg("user", facts));

        JsonNode message = aiClient.chat(messages, null);
        result.put("explanation", message.path("content").asText("（模型未返回内容）"));
        return result;
    }

    private String buildTraceFacts(JobTraceResponse trace) {
        StringBuilder sb = new StringBuilder();
        JobInfo target = trace.getTargetJob();
        sb.append("目标作业: ").append(target.getJobName())
          .append("（子系统 ").append(nullSafe(target.getProjectName()))
          .append("，脚本 ").append(nullSafe(target.getScriptName())).append("）\n");

        sb.append("上游链路条数: ").append(trace.getUpstreamPathCount()).append("\n");
        appendPaths(sb, "上游路径（从最上游到目标作业）", trace.getUpstreamPaths());
        sb.append("下游链路条数: ").append(trace.getDownstreamPathCount()).append("\n");
        appendPaths(sb, "下游路径（从目标作业到最下游）", trace.getDownstreamPaths());

        // 异常处理记录：让模型在给建议时能引用历史上的真实处置方式
        List<JobErrorRecord> records = trace.getErrorSolutions();
        if (records != null && !records.isEmpty()) {
            sb.append("链路中作业的历史异常处理记录（作业 | 报错时间 | 报错类型 | 处理方式）:\n");
            int shown = 0;
            for (JobErrorRecord record : records) {
                if (shown >= 12) {
                    sb.append("  ……其余 ").append(records.size() - shown).append(" 条已省略\n");
                    break;
                }
                sb.append("  - ").append(record.getJobName())
                  .append(" | ").append(nullSafe(record.getErrorTime()))
                  .append(" | ").append(nullSafe(record.getErrorType()))
                  .append(" | ").append(nullSafe(record.getSolution())).append("\n");
                shown++;
            }
        }
        return sb.toString();
    }

    private void appendPaths(StringBuilder sb, String title, List<List<JobInfo>> paths) {
        sb.append(title).append(":\n");
        if (paths == null || paths.isEmpty()) {
            sb.append("  （无）\n");
            return;
        }
        int shown = 0;
        for (List<JobInfo> path : paths) {
            if (shown >= MAX_PATHS_IN_PROMPT) {
                sb.append("  ……其余 ").append(paths.size() - shown).append(" 条已省略\n");
                break;
            }
            StringBuilder line = new StringBuilder();
            int limit = Math.min(path.size(), MAX_NODES_PER_PATH);
            for (int i = 0; i < limit; i++) {
                JobInfo job = path.get(i);
                if (i > 0) {
                    line.append(" -> ");
                }
                line.append(job.getJobName());
                if (job.getProjectName() != null) {
                    line.append("[").append(job.getProjectName()).append("]");
                }
            }
            if (path.size() > limit) {
                line.append(" -> ...(共").append(path.size()).append("个节点)");
            }
            sb.append("  ").append(++shown).append(". ").append(line).append("\n");
        }
    }

    private String mockExplanation(JobTraceResponse trace) {
        StringBuilder sb = new StringBuilder();
        sb.append("【结论】").append(trace.getTargetJob().getJobName())
          .append(" 位于子系统 ").append(nullSafe(trace.getTargetJob().getProjectName()))
          .append("，上游 ").append(trace.getUpstreamPathCount())
          .append(" 条、下游 ").append(trace.getDownstreamPathCount()).append(" 条链路。\n");
        sb.append("【上游】");
        if (trace.getUpstreamPathCount() == 0) {
            sb.append("无上游依赖，属于链路起点。\n");
        } else {
            sb.append("共有 ").append(trace.getUpstreamPathCount()).append(" 条上游来源，详见链路列表。\n");
        }
        sb.append("【下游】共有 ").append(trace.getDownstreamPathCount()).append(" 个下游影响方向。\n");
        sb.append("【建议】对上游首个作业设置产出校验，对本作业下游设置延迟告警。\n");
        sb.append("（当前为模拟模式，未调用大模型；配置 AI_API_KEY 后即为真实分析）");
        return sb.toString();
    }

    // ------------------------------------------------------------------ P1

    public Map<String, Object> chat(String userMessage, List<Map<String, String>> history) throws Exception {
        if (userMessage == null || userMessage.isBlank()) {
            throw new IllegalArgumentException("提问内容不能为空");
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(msg("system", CHAT_SYSTEM_PROMPT));
        if (history != null) {
            for (Map<String, String> turn : history) {
                String role = turn.get("role");
                String content = turn.get("content");
                if (role != null && content != null && !content.isBlank()) {
                    messages.add(msg(role, content));
                }
            }
        }
        messages.add(msg("user", userMessage));

        List<Map<String, Object>> toolCalls = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mock", props.isMock());

        if (props.isMock()) {
            result.put("reply", "（模拟模式）我可以帮你查询作业、文件、上下游链路。"
                    + "例如问：ENGINEER_A 有多少个作业？job_A_cd_IFM_AA_264 的下游有哪些？"
                    + "—— 配置 AI_API_KEY 后即为真实对话。");
            result.put("toolCalls", toolCalls);
            return result;
        }

        String reply = "";
        for (int round = 1; round <= props.getMaxToolRounds(); round++) {
            JsonNode message = aiClient.chat(messages, toolDefinitions());
            String content = message.path("content").asText("");
            JsonNode calls = message.path("tool_calls");

            if (calls.isArray() && !calls.isEmpty()) {
                // 把 assistant 的 tool_calls 原样回填，否则下一轮会丢上下文
                messages.add(mapper.convertValue(message, Map.class));

                for (JsonNode call : calls) {
                    String id = call.path("id").asText();
                    String name = call.path("function").path("name").asText();
                    String args = call.path("function").path("arguments").asText("{}");
                    String toolResult;
                    try {
                        toolResult = executeTool(name, args);
                    } catch (Exception e) {
                        log.warn("AI 工具执行失败: name={}, args={}, err={}", name, args, e.getMessage());
                        toolResult = "{\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}";
                    }

                    Map<String, Object> trace = new LinkedHashMap<>();
                    trace.put("name", name);
                    trace.put("arguments", args);
                    trace.put("resultPreview", toolResult.length() > 600
                            ? toolResult.substring(0, 600) + "..." : toolResult);
                    toolCalls.add(trace);

                    Map<String, Object> toolMsg = new LinkedHashMap<>();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", id);
                    toolMsg.put("content", toolResult);
                    messages.add(toolMsg);
                }
                continue;
            }

            reply = content;
            break;
        }

        if (reply.isBlank()) {
            reply = "（已达到工具调用轮次上限仍未得出结论，请把问题拆小一点再问）";
        }
        result.put("reply", reply);
        result.put("toolCalls", toolCalls);
        return result;
    }

    // ------------------------------------------------------------- tools

    private List<Map<String, Object>> toolDefinitions() {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("search_jobs",
                "按子系统或作业名关键字检索作业，返回总数与当前页作业列表。",
                schema(props -> {
                    props.put("projectName", str("子系统名，如 ENGINEER_A，可省略"));
                    props.put("jobName", str("作业名关键字，可省略"));
                    props.put("page", integer("页码，默认 1"));
                    props.put("pageSize", integer("每页条数，默认 10，最大 50"));
                })));
        tools.add(tool("trace_job",
                "查询指定作业的上下游链路，返回路径条数与路径列表。",
                schema(props -> {
                    props.put("jobName", str("作业名，必须精确"));
                    props.put("projectName", str("作业所属子系统，必须精确"));
                    props.put("upstreamMaxLength", integer("上游最大深度，默认 3，最大 10"));
                    props.put("downstreamMaxLength", integer("下游最大深度，默认 3，最大 10"));
                }, "jobName", "projectName")));
        tools.add(tool("job_topology_summary",
                "返回某个作业拓扑的规模摘要（节点数、边数、按类型统计、文件数），适合判断影响面大小。",
                schema(props -> {
                    props.put("jobName", str("作业名"));
                    props.put("projectName", str("子系统名"));
                    props.put("upstreamMaxLength", integer("上游深度，默认 3"));
                    props.put("downstreamMaxLength", integer("下游深度，默认 3"));
                }, "jobName", "projectName")));
        tools.add(tool("subsystem_summary",
                "返回某个子系统的作业数与依赖边数等概览，适合回答\"某子系统有多少作业\"。",
                schema(props -> props.put("projectName", str("子系统名，如 ENGINEER_A")), "projectName")));
        tools.add(tool("search_files",
                "按文件名或文件分类检索文件，返回总数与文件列表（含所属子系统、关联作业）。",
                schema(props -> {
                    props.put("fileName", str("文件名关键字，可省略"));
                    props.put("fileCategory", str("文件分类，如 数据文件，可省略"));
                    props.put("page", integer("页码，默认 1"));
                    props.put("pageSize", integer("每页条数，默认 10，最大 50"));
                })));
        tools.add(tool("job_error_records",
                "查询某个作业的历史异常处理记录（作业名、报错时间、报错类型、处理方式）。"
                + "当用户问「这个作业以前出过什么问题」「怎么处理」「有没有处置经验」时使用。",
                schema(props -> props.put("jobName", str("作业名，必须精确")), "jobName")));
        tools.add(tool("error_statistics",
                "按子系统统计历史异常：高频报错类型 Top N 与高频处置方案 Top N。"
                + "当用户问「哪个子系统报错最多」「各系统常见问题」「处置方案排行」时使用。",
                schema(props -> props.put("topN", integer("每个子系统返回的 Top N，默认 5，最大 20")))));
        return tools;
    }

    /** 供外部系统对接：返回 OpenAI 格式的工具定义 */
    public List<Map<String, Object>> listTools() {
        return toolDefinitions();
    }

    /** 供外部系统对接：按名字执行工具，返回 JSON 字符串 */
    public String callTool(String name, String argsJson) throws Exception {
        return executeTool(name, argsJson);
    }

    private String executeTool(String name, String argsJson) throws Exception {
        JsonNode args = argsJson == null || argsJson.isBlank() ? mapper.createObjectNode() : mapper.readTree(argsJson);

        switch (name) {
            case "search_jobs": {
                JobSearchRequest req = new JobSearchRequest();
                req.setProjectName(text(args, "projectName"));
                req.setJobName(text(args, "jobName"));
                req.setPage(Math.max(1, intVal(args, "page", 1)));
                req.setPageSize(clamp(intVal(args, "pageSize", 10), 1, 50));
                JobSearchResponse resp = nebulaService.searchJobs(req);
                return mapper.writeValueAsString(resp);
            }
            case "trace_job": {
                String job = require(args, "jobName");
                String project = require(args, "projectName");
                JobTraceResponse resp = nebulaService.traceJobPaths(job, project,
                        clamp(intVal(args, "upstreamMaxLength", 3), 1, 10),
                        clamp(intVal(args, "downstreamMaxLength", 3), 1, 10));
                return mapper.writeValueAsString(resp);
            }
            case "job_topology_summary": {
                String job = require(args, "jobName");
                String project = require(args, "projectName");
                GraphData data = nebulaService.getJobGraphData(job, project,
                        clamp(intVal(args, "upstreamMaxLength", 3), 1, 10),
                        clamp(intVal(args, "downstreamMaxLength", 3), 1, 10));
                return mapper.writeValueAsString(summarizeGraph(data));
            }
            case "subsystem_summary": {
                String project = require(args, "projectName");
                GraphData data = nebulaService.getSubsystemGraphData(project);
                return mapper.writeValueAsString(summarizeGraph(data));
            }
            case "search_files": {
                FileSearchRequest req = FileSearchRequest.builder()
                        .fileName(text(args, "fileName"))
                        .fileCategory(text(args, "fileCategory"))
                        .page(Math.max(1, intVal(args, "page", 1)))
                        .pageSize(clamp(intVal(args, "pageSize", 10), 1, 50))
                        .build();
                FileSearchResponse resp = nebulaService.searchFiles(req);
                return mapper.writeValueAsString(resp);
            }
            case "job_error_records": {
                String job = require(args, "jobName");
                return mapper.writeValueAsString(
                        nebulaService.fetchErrorSolutions(Collections.singletonList(job)));
            }
            case "error_statistics": {
                int topN = clamp(intVal(args, "topN", 5), 1, 20);
                return mapper.writeValueAsString(errorStatsService.build(topN));
            }
            default:
                throw new IllegalArgumentException("未知工具: " + name);
        }
    }

    /** 把整图压成"统计 + 少量样本"，避免把上千条边塞给模型 */
    private Map<String, Object> summarizeGraph(GraphData data) {
        Map<String, Object> summary = new LinkedHashMap<>();
        List<GraphNode> nodes = data.getNodes() == null ? Collections.emptyList() : data.getNodes();
        List<GraphEdge> edges = data.getEdges() == null ? Collections.emptyList() : data.getEdges();

        Map<String, Integer> nodeTypes = new LinkedHashMap<>();
        Map<String, Integer> edgeTypes = new LinkedHashMap<>();
        List<String> jobSamples = new ArrayList<>();
        for (GraphNode node : nodes) {
            nodeTypes.merge(node.getType() == null ? "unknown" : node.getType(), 1, Integer::sum);
            if ("job".equals(node.getType()) && jobSamples.size() < 10) {
                jobSamples.add(node.getId());
            }
        }
        for (GraphEdge edge : edges) {
            edgeTypes.merge(edge.getType() == null ? "unknown" : edge.getType(), 1, Integer::sum);
        }

        summary.put("nodeCount", nodes.size());
        summary.put("edgeCount", edges.size());
        summary.put("nodeTypes", nodeTypes);
        summary.put("edgeTypes", edgeTypes);
        summary.put("sampleJobs", jobSamples);
        summary.put("note", "这是规模摘要，不是全量明细；需要具体链路请用 trace_job");
        return summary;
    }

    // ------------------------------------------------------------- helpers

    private Map<String, Object> tool(String name, String description, Map<String, Object> parameters) {
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name);
        fn.put("description", description);
        fn.put("parameters", parameters);

        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("type", "function");
        wrapper.put("function", fn);
        return wrapper;
    }

    private Map<String, Object> schema(java.util.function.Consumer<Map<String, Object>> filler, String... required) {
        Map<String, Object> properties = new LinkedHashMap<>();
        filler.accept(properties);

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", Arrays.asList(required));
        schema.put("additionalProperties", false);
        return schema;
    }

    private Map<String, Object> str(String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "string");
        m.put("description", desc);
        return m;
    }

    private Map<String, Object> integer(String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "integer");
        m.put("description", desc);
        return m;
    }

    private Map<String, Object> msg(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    private String text(JsonNode args, String field) {
        JsonNode node = args.path(field);
        return node.isMissingNode() || node.isNull() ? null : node.asText();
    }

    private int intVal(JsonNode args, String field, int def) {
        JsonNode node = args.path(field);
        return node.isMissingNode() || node.isNull() ? def : node.asInt(def);
    }

    private String require(JsonNode args, String field) {
        String v = text(args, field);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("缺少必填参数: " + field);
        }
        return v;
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private String nullSafe(String s) {
        return s == null ? "-" : s;
    }

    // ------------------------------------------------------------- prompts

    private static final String EXPLAIN_SYSTEM_PROMPT =
            "你是资深批处理调度运维专家。你会收到一份「作业链路事实表」，请只依据事实写中文分析，"
            + "严禁编造事实中不存在的作业名、文件名或子系统。\n"
            + "输出用 Markdown（会被前端渲染成富文本，不要输出 ```markdown 外壳），结构：\n"
            + "用二级标题分四段：`## 结论`、`## 上游`、`## 下游`、`## 建议`。\n"
            + "- 结论：一句话说明该作业在链路中的位置与整体风险，可用 **加粗** 强调关键词；\n"
            + "- 上游：说明上游条数、是否跨子系统、关键输入来源；没有上游就写「无上游依赖」；\n"
            + "- 下游：说明下游条数、最深层级、是否跨子系统扩散；\n"
            + "- 建议：不超过 2 条，用有序列表。\n"
            + "图：如果上游或下游存在**分支**或**跨子系统**，在「下游」段落后附一张 mermaid 图；"
            + "单链直上直下、不跨系统时可省略。图的要求：\n"
            + "1) 用 ```mermaid 代码块，图类型必须写 `graph LR`；\n"
            + "2) 节点 id 用 n1、n2…，标签写成 `n1[\"作业名\"]`，标签里只能是事实中出现的作业名；\n"
            + "3) 边用 `n1 --> n2`，跨子系统的边在标签里注明，例如 `n2 -->|跨系统| n3`；\n"
            + "4) 最多 10 个节点，只画关键主干，不要穷举所有路径；\n"
            + "5) 目标作业用 `n0[\"作业名（目标）\"]` 单独标出。\n"
            + "如果事实里带「历史异常处理记录」，【建议】要优先沿用其中的真实处置方式，并注明来自哪条历史记录；"
            + "没有记录就基于链路结构给通用建议，不要编造历史。\n"
            + "全文不超过 450 字（不含图）。";

    private static final String CHAT_SYSTEM_PROMPT =
            "你是「批量作业链路管理平台」的智能助手，可以调用工具查询 NebulaGraph 中的作业依赖图。\n"
            + "数据模型：\n"
            + "- 点 job(job_name, project_name, script_name)、project(project_name)、file(file_name, file_type, file_category)\n"
            + "- 边 BELONGS_TO(作业→子系统)、DEPENDS_ON_JOB(上游作业→下游作业，属性 dependency_type=INTERNAL/EXTERNAL，"
            + "跨系统时带 upstream_file_name / received_file_name)、INPUT_FILE(文件→作业)、OUTPUT_FILE(作业→文件)\n"
            + "- 现有子系统：ENGINEER_A / ENGINEER_B / ENGINEER_C / ENGINEER_D，各约 1000 个作业\n"
            + "- 另有异常处理记录 job_error(job_name, error_time, error_type, solution)，"
            + "表示某作业历史上报过什么错、当时怎么处理的；用 job_error_records 工具查询。"
            + "回答「以前怎么处理/有没有处置经验」时必须先查它，不要编造。\n"
            + "回答格式（前端会渲染 Markdown，不要输出 ```markdown 外壳）：\n"
            + "1. 用 `##` 小标题分块，用 `-` 列点，用 **加粗** 强调关键结论；\n"
            + "2. 涉及上下游链路、影响面、跨子系统时，**必须**附一张 mermaid 图：\n"
            + "   - 用 ```mermaid 代码块且图类型为 `graph LR`；\n"
            + "   - 节点 id 用 n1、n2…，标签写成 `n1[\"作业名\"]`，标签只能是工具返回过的作业名；\n"
            + "   - 边 `n1 --> n2`，跨系统的边写 `n1 -->|跨系统| n2`；\n"
            + "   - 最多 12 个节点，只画主干与关键分支，不要穷举；\n"
            + "3. 只是数量统计、单点查询这类不含链路关系的问题，不要画图。\n"
            + "其他规则：\n"
            + "1. 回答必须基于工具返回结果，不要凭空猜测作业名或数量；\n"
            + "2. 需要数据时先调用工具，可以连续调用多个工具；\n"
            + "3. 引用作业名、文件名时必须与工具返回完全一致；\n"
            + "4. 用中文回答，简洁；\n"
            + "5. 工具没有返回数据时明确说「没有查到」，不要编造；\n"
            + "6. 只做只读查询，不主动建议删除/修改操作。";
}
