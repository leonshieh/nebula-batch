package com.nebula.backend.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nebula.backend.service.AiAssistantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具接口：把内部只读工具暴露给外部系统（其它 Agent / 业务平台）调用。
 *
 *  - GET  /api/tools        返回 OpenAI tools 格式的工具清单
 *  - POST /api/tools/call   { "name": "trace_job", "arguments": { ... } } 或 arguments 为 JSON 字符串
 *
 * 工具全部只读，不会修改图库数据。
 */
@Slf4j
@RestController
@RequestMapping("/api/tools")
@RequiredArgsConstructor
public class ToolController {

    private final AiAssistantService assistantService;
    private final ObjectMapper mapper = new ObjectMapper();

    @GetMapping
    public Map<String, Object> list() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tools", assistantService.listTools());
        return out;
    }

    @PostMapping("/call")
    public ResponseEntity<Map<String, Object>> call(@RequestBody Map<String, Object> body) {
        String name = body.get("name") == null ? null : String.valueOf(body.get("name"));
        if (name == null || name.isBlank()) {
            return ResponseEntity.badRequest().body(error("缺少 name"));
        }
        Object rawArgs = body.get("arguments");
        String argsJson;
        try {
            if (rawArgs == null) {
                argsJson = "{}";
            } else if (rawArgs instanceof String) {
                argsJson = ((String) rawArgs).isBlank() ? "{}" : (String) rawArgs;
            } else {
                argsJson = mapper.writeValueAsString(rawArgs);
            }
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(error("arguments 解析失败: " + e.getMessage()));
        }

        try {
            String result = assistantService.callTool(name, argsJson);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("tool", name);
            out.put("result", mapper.readTree(result));
            return ResponseEntity.ok(out);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(error(e.getMessage()));
        } catch (Exception e) {
            log.error("工具执行失败: name={}, args={}", name, argsJson, e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error(e.getMessage()));
        }
    }

    private Map<String, Object> error(String msg) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("error", msg);
        return out;
    }
}
