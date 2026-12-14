package com.nebula.backend.controller;

import com.nebula.backend.service.DataImportService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 批量同步辅助接口（供 scripts/batch_import.py 的 --sync 使用）：
 *
 *  - GET  /api/admin/jobs/names?projectName=XX   列出子系统下全部作业名
 *  - POST /api/admin/jobs/delete {"jobs":[...]}  批量删除作业（连带边）
 *
 * 都在 /api/admin/** 下，需要 X-Admin-Token。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/jobs")
@RequiredArgsConstructor
public class AdminJobMaintenanceController {

    private final DataImportService dataImportService;

    @GetMapping("/export")
    public ResponseEntity<String> export(@RequestParam String projectName) {
        try {
            String csv = dataImportService.exportJobsCsv(projectName);
            String filename = "jobs-" + projectName.replaceAll("[^\\w\\u4e00-\\u9fff-]", "_") + ".csv";
            return ResponseEntity.ok()
                    .header("Content-Type", "text/csv; charset=UTF-8")
                    .header("Content-Disposition", "attachment; filename=backup.csv; filename*=UTF-8''" + filename)
                    .body(csv);
        } catch (DataImportService.ImportException e) {
            return ResponseEntity.badRequest().body("{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    @GetMapping("/names")
    public ResponseEntity<Map<String, Object>> names(@RequestParam String projectName) {
        try {
            List<String> names = dataImportService.listJobNames(projectName);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("projectName", projectName);
            out.put("total", names.size());
            out.put("jobs", names);
            return ResponseEntity.ok(out);
        } catch (DataImportService.ImportException e) {
            return ResponseEntity.badRequest().body(error(e.getMessage()));
        }
    }

    @PostMapping("/delete")
    public ResponseEntity<Map<String, Object>> delete(@RequestBody DeleteRequest req) {
        try {
            Map<String, Object> result = dataImportService.deleteJobs(req.getJobs());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.putAll(result);
            return ResponseEntity.ok(out);
        } catch (DataImportService.ImportException e) {
            return ResponseEntity.badRequest().body(error(e.getMessage()));
        }
    }

    private Map<String, Object> error(String msg) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("error", msg);
        return out;
    }

    @Data
    public static class DeleteRequest {
        private List<String> jobs;
    }
}
