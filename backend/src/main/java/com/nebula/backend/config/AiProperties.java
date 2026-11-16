package com.nebula.backend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI 助手配置（OpenAI 兼容协议）。
 *
 * 支持 DeepSeek / 通义千问 compatible-mode / OpenAI / 内网 vLLM，
 * 只要 base-url 指向兼容端点即可。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    /** 总开关 */
    private boolean enabled = true;

    /** 模拟模式：不调模型，返回固定文本，用于联调前端 */
    private boolean mock = false;

    /** 兼容端点，例如 https://api.deepseek.com 或 https://dashscope.aliyuncs.com/compatible-mode/v1 */
    private String baseUrl = "https://api.deepseek.com";

    private String apiKey = "";

    private String model = "deepseek-chat";

    private double temperature = 0.2;

    /** 工具调用最大轮次，防止死循环 */
    private int maxToolRounds = 4;

    private int timeoutSeconds = 120;

    /** 是否允许模型直接执行只读 nGQL（默认关闭） */
    private boolean allowNgql = false;
}
