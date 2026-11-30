package com.nebula.backend.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 后台登录校验：/backend 页面输入 token 后调这里确认。
 * 真正做校验的是 {@code AdminAuthInterceptor}——能进到本方法说明 token 已通过。
 */
@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    @GetMapping("/verify")
    public ResponseEntity<Map<String, Object>> verify() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("scope", "admin");
        return ResponseEntity.ok(body);
    }
}
