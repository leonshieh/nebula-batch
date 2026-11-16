package com.nebula.backend.config;

import com.vesoft.nebula.client.graph.NebulaPoolConfig;
import com.vesoft.nebula.client.graph.data.HostAddress;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Collections;
import java.util.List;

@Slf4j
@Configuration
@ConfigurationProperties(prefix = "nebula")
@Data
public class NebulaConfig {

    private String host;
    private int port;
    private String username;
    private String password;
    private String space;
    private int connectionPoolSize = 30;
    private int timeout = 60000;
    private int idleTime = 0;
    private int intervalIdle = 0;

    /**
     * 启动时重试连接 NebulaGraph（修复点）。
     *
     * 原实现只 init 一次，失败仅打日志并返回未初始化的连接池，
     * 于是"图库比后端晚就绪"就会让服务永久不可用、只能重启容器。
     * 现在最多重试 40 次 × 3 秒（约 2 分钟），可容忍 compose 启动顺序抖动。
     */
    @Bean(destroyMethod = "close")
    public NebulaPool nebulaPool() {
        List<HostAddress> addresses = Collections.singletonList(new HostAddress(host, port));
        NebulaPoolConfig config = new NebulaPoolConfig();
        config.setMaxConnSize(connectionPoolSize);
        config.setTimeout(timeout);
        config.setIdleTime(idleTime);
        config.setIntervalIdle(intervalIdle);

        final int maxAttempts = 40;
        NebulaPool pool = new NebulaPool();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                pool = new NebulaPool();
                pool.init(addresses, config);
                log.info("成功连接到 NebulaGraph: {}:{}, 连接池大小: {} (第 {} 次尝试)",
                        host, port, connectionPoolSize, attempt);
                return pool;
            } catch (Exception e) {
                log.warn("连接 NebulaGraph 失败({}/{}): {}:{} - {}", attempt, maxAttempts,
                        host, port, e.getMessage());
                try {
                    Thread.sleep(3000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        log.error("无法连接 NebulaGraph {}:{}，服务已启动但图查询会失败；"
                + "请检查 NEBULA_HOST 与图库状态后重启后端容器", host, port);
        return pool;
    }
}
