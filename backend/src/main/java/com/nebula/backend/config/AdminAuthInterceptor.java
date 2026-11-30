package com.nebula.backend.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 后台管理入口的 token 鉴权。/backend 页面里的所有写操作都走 /api/admin/** 与 /api/maintenance/**，
 * 没有有效 token 一律 401，避免任何人拿到内网地址就能删图数据。
 *
 * <p>token 来源：环境变量 {@code ADMIN_TOKEN}（docker compose 从 .env 注入）。
 * 未配置时后台直接拒绝访问（fail closed），而不是默认放行。
 */
@Slf4j
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Admin-Token";

    private final String token;

    public AdminAuthInterceptor(@Value("${admin.token:}") String token) {
        this.token = token == null ? "" : token.trim();
        if (this.token.isEmpty()) {
            log.warn("未配置 ADMIN_TOKEN，后台管理接口将全部返回 503；请在 .env 中设置后重启 backend");
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        // CORS 预检不带自定义头，直接放行
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        if (token.isEmpty()) {
            reject(response, 503, "服务端未配置 ADMIN_TOKEN，后台管理已关闭");
            return false;
        }
        String given = request.getHeader(HEADER);
        if (given == null || given.isBlank()) {
            String auth = request.getHeader("Authorization");
            if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
                given = auth.substring(7);
            }
        }
        if (given != null && constantTimeEquals(given.trim(), token)) {
            return true;
        }
        // 失败时稍微延迟，给暴力猜 token 增加成本
        Thread.sleep(250L);
        log.warn("后台接口鉴权失败 - path={}, remote={}", request.getRequestURI(), request.getRemoteAddr());
        reject(response, 401, "管理员 token 无效或已过期");
        return false;
    }

    private void reject(HttpServletResponse response, int status, String message) throws Exception {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
        response.getWriter().flush();
    }

    private boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
