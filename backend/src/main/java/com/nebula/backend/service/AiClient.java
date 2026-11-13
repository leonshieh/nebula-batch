package com.nebula.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nebula.backend.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 OpenAI 兼容客户端（/chat/completions）。
 *
 * 只用 JDK 自带的 java.net.http.HttpClient，不引入任何新依赖，
 * 兼容 DeepSeek、通义 compatible-mode、OpenAI、vLLM 等。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiClient {

    private final AiProperties props;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    public boolean isConfigured() {
        return props.isMock() || (props.getApiKey() != null && !props.getApiKey().isBlank());
    }

    /**
     * 调用一次对话接口，返回 choices[0].message 节点。
     * 该节点可能带 content，也可能带 tool_calls。
     */
    public JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", props.getModel());
        body.put("messages", messages);
        body.put("temperature", props.getTemperature());
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }

        String url = props.getBaseUrl().replaceAll("/+$", "") + "/chat/completions";
        String payload = mapper.writeValueAsString(body);

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + props.getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();

        long start = System.currentTimeMillis();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        log.info("AI 调用完成: url={}, model={}, http={}, 耗时={}ms",
                url, props.getModel(), response.statusCode(), System.currentTimeMillis() - start);

        if (response.statusCode() / 100 != 2) {
            throw new RuntimeException("AI 接口返回 HTTP " + response.statusCode() + ": " + truncate(response.body()));
        }

        JsonNode root = mapper.readTree(response.body());
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new RuntimeException("AI 返回格式异常: " + truncate(response.body()));
        }
        return choices.get(0).path("message");
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    private String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 500 ? s : s.substring(0, 500) + "...";
    }
}
