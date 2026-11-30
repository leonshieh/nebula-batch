package com.nebula.backend.config;

import com.nebula.backend.service.CombinedJobErrorSource;
import com.nebula.backend.service.JobErrorSource;
import com.nebula.backend.service.NebulaJobErrorSource;
import com.nebula.backend.service.NebulaService;
import com.nebula.backend.service.SqliteJobErrorSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 异常记录数据来源装配（链路「异常统计」的数据接入层）。
 *
 * <p>统计服务只依赖 {@link JobErrorSource}，具体来源由配置 {@code job_error.source} 决定：
 * <ul>
 *   <li>{@code nebula}：仅 Nebula 图库 job_error；</li>
 *   <li>{@code sqlite}：仅本地 sqlite（job_error -> sqlite 迁移的数据）；</li>
 *   <li>{@code both}（默认）：Nebula + sqlite 合并，按 VID 去重、Nebula 优先。</li>
 * </ul>
 *
 * <p>sqlite 文件路径由 {@code job_error.db} 配置（默认容器内 {@code /app/data/job_error.sqlite}，
 * 部署时通过 docker-compose 挂载 {@code ./batch-job/data} 到 {@code /app/data}）。
 *
 * <p>可用环境变量覆盖：{@code JOB_ERROR_SOURCE}、{@code JOB_ERROR_DB}。
 */
@Configuration
public class JobErrorSourceConfig {

    @Bean
    public NebulaJobErrorSource nebulaJobErrorSource(NebulaService nebulaService) {
        return new NebulaJobErrorSource(nebulaService);
    }

    @Bean
    public SqliteJobErrorSource sqliteJobErrorSource(
            @Value("${job_error.db:/app/data/job_error.sqlite}") String dbPath) {
        return new SqliteJobErrorSource(dbPath);
    }

    /** 统计服务真正注入的数据源：按配置选择，@Primary 保证注入唯一。 */
    @Bean
    @Primary
    public JobErrorSource jobErrorSource(
            NebulaJobErrorSource nebulaSource,
            SqliteJobErrorSource sqliteSource,
            @Value("${job_error.source:both}") String source) {
        return switch (source == null ? "" : source.trim().toLowerCase()) {
            case "nebula" -> nebulaSource;
            case "sqlite" -> sqliteSource;
            default -> new CombinedJobErrorSource(nebulaSource, sqliteSource);
        };
    }
}
