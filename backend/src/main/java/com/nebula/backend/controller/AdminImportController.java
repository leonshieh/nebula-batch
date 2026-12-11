package com.nebula.backend.controller;

import com.nebula.backend.service.DataImportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 后台管理 · 数据导入接口。
 *
 * <p>三个导入入口共用同一套语义：
 * <ul>
 *   <li>{@code dryRun=true}（默认）只解析校验，返回预览和错误，不写任何数据；</li>
 *   <li>{@code dryRun=false} 才真正写库，返回写入统计。</li>
 * </ul>
 * 前端先预览、再确认导入，避免一次误传污染图库。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/import")
@RequiredArgsConstructor
public class AdminImportController {

    private final DataImportService dataImportService;

    @PostMapping(value = "/jobs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> importJobs(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestParam(required = false) String mode) {
        // mode=sync：按表对齐，删除本文件涉及的子系统里、表里已经没有的作业
        boolean sync = "sync".equalsIgnoreCase(mode);
        return run("jobs", file, () -> dataImportService.importJobs(read(file), dryRun, sync));
    }

    @PostMapping(value = "/edges", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> importEdges(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return run("edges", file, () -> dataImportService.importEdges(read(file), dryRun));
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> importFiles(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return run("files", file, () -> dataImportService.importFiles(read(file), dryRun));
    }

    @PostMapping(value = "/errors", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> importErrors(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return run("errors", file, () -> dataImportService.importErrors(read(file), dryRun));
    }

    /** 导入说明：列的别名、行数上限，前端用来渲染帮助文案。 */
    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("maxRows", dataImportService.getMaxRows());
        Map<String, Object> types = new LinkedHashMap<>();
        types.put("jobs", Map.of(
                "label", "作业与链路",
                "required", new String[]{"作业名称", "子系统名称"},
                "optional", new String[]{"中文名称", "脚本名称", "操作步骤序号", "依赖作业"},
                "note", "依赖作业用空格分隔多个上游作业；上游在本文件或图库中不存在时该条依赖跳过"));
        types.put("edges", Map.of(
                "label", "链路关系",
                "required", new String[]{"源作业", "目标作业"},
                "optional", new String[]{"依赖类型", "上游文件名称", "接收文件名称"},
                "note", "只连接已存在的作业；依赖类型取 INTERNAL / EXTERNAL，留空默认 INTERNAL"));
        types.put("files", Map.of(
                "label", "文件与边",
                "required", new String[]{"文件名"},
                "optional", new String[]{"中文名称", "子系统名称", "文件类型", "文件分类", "方向", "关联作业", "描述"},
                "note", "方向填 input（文件→作业）或 output（作业→文件），配合关联作业建立输入/输出文件边；文件类型留空按扩展名推断"));
        types.put("errors", Map.of(
                "label", "异常记录",
                "required", new String[]{"作业名称", "报错时间"},
                "optional", new String[]{"报错类型", "处理方式"},
                "note", "报错时间格式 yyyy-MM-dd HH:mm:ss；VID=作业名#时间，重复导入按覆盖处理"));
        out.put("types", types);
        return out;
    }

    /** 下载 CSV 模板（带 BOM，Excel 双击打开不乱码）。 */
    @GetMapping("/template/{type}")
    public ResponseEntity<byte[]> template(@PathVariable String type) {
        String csv;
        String filename;
        switch (type) {
            case "jobs" -> {
                csv = "作业名称,子系统名称,脚本名称,操作步骤序号,依赖作业\n"
                        + "job_A_demo_001,ENGINEER_A,job_A_demo_001.sh,1,\n"
                        + "job_A_demo_002,ENGINEER_A,job_A_demo_002.sh,2,job_A_demo_001\n";
                filename = "template_jobs.csv";
            }
            case "edges" -> {
                csv = "源作业,目标作业,依赖类型,上游文件名称,接收文件名称\n"
                        + "job_A_demo_001,job_A_demo_002,INTERNAL,,\n";
                filename = "template_edges.csv";
            }
            case "files" -> {
                csv = "文件名,中文名称,子系统名称,文件类型,文件分类,方向,关联作业,描述\n"
                        + "job_A_demo_001_output_1001.csv,订单装载结果,ENGINEER_A,csv,数据文件,output,job_A_demo_001,装载作业输出\n"
                        + "job_A_demo_002_input_1002.csv,订单加工输入,ENGINEER_A,csv,数据文件,input,job_A_demo_002,加工作业输入\n";
                filename = "template_files.csv";
            }
            case "errors" -> {
                csv = "作业名称,报错时间,报错类型,处理方式\n"
                        + "job_A_demo_001,2026-11-20 03:15:00,上游文件未到达,等待上游产出后重跑\n";
                filename = "template_errors.csv";
            }
            default -> {
                return ResponseEntity.badRequest().build();
            }
        }
        byte[] body = ("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return ResponseEntity.ok().headers(headers).body(body);
    }

    // ---------------- 内部 ----------------

    private byte[] read(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new DataImportService.ImportException("请先选择 CSV 文件");
        }
        try {
            return file.getBytes();
        } catch (Exception e) {
            throw new DataImportService.ImportException("读取文件失败: " + e.getMessage());
        }
    }

    private ResponseEntity<Map<String, Object>> run(String type, MultipartFile file,
                                                    java.util.function.Supplier<Map<String, Object>> action) {
        try {
            Map<String, Object> body = action.get();
            log.info("CSV 导入完成 - type={}, fileName={}, dryRun={}, total={}, valid={}",
                    type, file.getOriginalFilename(), body.get("dryRun"),
                    body.get("totalRows"), body.get("validRows"));
            return ResponseEntity.ok(body);
        } catch (DataImportService.ImportException e) {
            log.warn("CSV 导入校验失败 - type={}, err={}", type, e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("CSV 导入异常 - type={}, err={}", type, e.getMessage(), e);
            return ResponseEntity.internalServerError().body(Map.of("error", "导入失败: " + e.getMessage()));
        }
    }
}
