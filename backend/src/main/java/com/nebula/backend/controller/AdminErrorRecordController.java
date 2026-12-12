package com.nebula.backend.controller;

import com.nebula.backend.service.DataImportService;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单条异常处理记录写入（供 dd-bridge 等外部入口调用）。
 *
 * POST /api/admin/errors/record?dryRun=true|false
 * Body: {"jobName":"ABSS00","errorTime":"2026-12-12 08:00","errorType":"...","solution":"..."}
 *
 * 路径在 /api/admin/** 下，走管理员 token 校验（X-Admin-Token）。
 * dryRun=true 只做校验并返回是否会覆盖，不写库。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/errors")
@RequiredArgsConstructor
public class AdminErrorRecordController {

    private final DataImportService dataImportService;

    @PostMapping("/record")
    public ResponseEntity<Map<String, Object>> record(
            @RequestBody RecordRequest req,
            @RequestParam(defaultValue = "false") boolean dryRun) {
        try {
            Map<String, Object> out = dataImportService.saveErrorRecord(
                    req.getJobName(), req.getErrorTime(), req.getErrorType(), req.getSolution(), dryRun);
            out.put("ok", true);
            return ResponseEntity.ok(out);
        } catch (DataImportService.ImportException e) {
            return ResponseEntity.badRequest().body(error(e.getMessage()));
        } catch (Exception e) {
            log.error("写入异常记录失败: job={}, time={}", req.getJobName(), req.getErrorTime(), e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error(e.getMessage()));
        }
    }

    private Map<String, Object> error(String msg) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("error", msg);
        return out;
    }

    @Data
    public static class RecordRequest {
        @NotBlank
        private String jobName;
        @NotBlank
        private String errorTime;
        private String errorType;
        private String solution;
    }
}
