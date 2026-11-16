package com.nebula.backend.controller;

import com.nebula.backend.config.AiProperties;
import com.nebula.backend.dto.AiChatRequest;
import com.nebula.backend.dto.JobTraceRequest;
import com.nebula.backend.service.AiAssistantService;
import com.nebula.backend.service.AiClient;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 能力入口：
 *  - GET  /api/ai/status          查看是否配置好（前端据此决定是否显示入口）
 *  - POST /api/ai/explain-trace   P0：把链路事实翻译成中文分析
 *  - POST /api/ai/chat            P1：工具调用式对话
 */
@Slf4j
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiAssistantService assistantService;
    private final AiClient aiClient;
    private final AiProperties props;

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", props.isEnabled());
        result.put("configured", aiClient.isConfigured());
        result.put("mock", props.isMock());
        result.put("model", props.getModel());
        result.put("baseUrl", props.getBaseUrl());
        return result;
    }

    @PostMapping("/explain-trace")
    public ResponseEntity<Map<String, Object>> explainTrace(@Valid @RequestBody JobTraceRequest request) {
        if (!props.isEnabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(error("AI 功能未启用"));
        }
        if (!aiClient.isConfigured()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(error("未配置 AI_API_KEY（可在 nebula-deploy/.env 中设置后重启 backend）"));
        }
        try {
            return ResponseEntity.ok(assistantService.explainTrace(request));
        } catch (Exception e) {
            log.error("AI 解读失败: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error("AI 解读失败: " + e.getMessage()));
        }
    }

    @PostMapping("/chat")
    public ResponseEntity<Map<String, Object>> chat(@RequestBody AiChatRequest request) {
        if (!props.isEnabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(error("AI 功能未启用"));
        }
        if (!aiClient.isConfigured()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(error("未配置 AI_API_KEY（可在 nebula-deploy/.env 中设置后重启 backend）"));
        }
        try {
            return ResponseEntity.ok(assistantService.chat(request.getMessage(), request.getHistory()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(error(e.getMessage()));
        } catch (Exception e) {
            log.error("AI 对话失败: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error("AI 对话失败: " + e.getMessage()));
        }
    }

    private Map<String, Object> error(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        return body;
    }
}
