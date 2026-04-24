package com.nebula.backend.config;

import com.vesoft.nebula.client.graph.NebulaPoolConfig;
import com.vesoft.nebula.client.graph.data.HostAddress;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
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

    @Bean(destroyMethod = "close")
    public NebulaPool nebulaPool() {
        NebulaPool nebulaPool = new NebulaPool();
        try {
            List<HostAddress> addresses = Arrays.asList(new HostAddress(host, port));
            NebulaPoolConfig config = new NebulaPoolConfig();
            config.setMaxConnSize(connectionPoolSize);
            config.setTimeout(timeout);
            config.setIdleTime(idleTime);
            config.setIntervalIdle(intervalIdle);

            nebulaPool.init(addresses, config);
            log.info("成功连接到 NebulaGraph: {}:{}, 连接池大小: {}", host, port, connectionPoolSize);
        } catch (Exception e) {
            log.error("连接 NebulaGraph 失败: {}", e.getMessage());
        }
        return nebulaPool;
    }
}
