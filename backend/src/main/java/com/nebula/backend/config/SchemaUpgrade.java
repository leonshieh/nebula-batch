package com.nebula.backend.config;

import com.vesoft.nebula.client.graph.data.ResultSet;
import com.vesoft.nebula.client.graph.net.NebulaPool;
import com.vesoft.nebula.client.graph.net.Session;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 轻量 schema 升级：给 job / file 补「中文名称」属性。
 *
 * <p>老库没有这两个属性，查询带 job.job_name_cn 会直接报错。这里在启动时 best-effort 补一下，
 * 失败也不影响启动（查询侧还有一次降级重试）。
 *
 * <p>NebulaGraph 的 ALTER TAG ADD 在属性已存在时会报错，直接忽略即可。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SchemaUpgrade implements ApplicationRunner {

    private final NebulaPool nebulaPool;
    private final NebulaConfig nebulaConfig;

    @Override
    public void run(ApplicationArguments args) {
        Session session = null;
        try {
            session = nebulaPool.getSession(nebulaConfig.getUsername(), nebulaConfig.getPassword(), true);
            if (session == null) {
                return;
            }
            ResultSet use = session.execute("USE " + nebulaConfig.getSpace());
            if (!use.isSucceeded()) {
                log.warn("schema 升级跳过：使用空间失败 {}", use.getErrorMessage());
                return;
            }
            alter(session, "ALTER TAG job ADD (job_name_cn string)", "job.job_name_cn");
            alter(session, "ALTER TAG file ADD (file_name_cn string)", "file.file_name_cn");
            alter(session, "ALTER TAG job ADD (main_job_name string, is_first_node string, "
                    + "alert_contact string, report_date string)", "job 调度表扩展字段");
        } catch (Exception e) {
            log.warn("schema 升级失败（不影响启动，中文名可能不可用）: {}", e.getMessage());
        } finally {
            if (session != null) {
                try {
                    session.release();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
    }

    private void alter(Session session, String ngql, String prop) {
        try {
            ResultSet rs = session.execute(ngql);
            if (rs.isSucceeded()) {
                log.info("schema 升级：已添加属性 {}", prop);
            } else {
                // 属性已存在 / 标签不存在都会走到这里，属于正常情况
                log.debug("schema 升级跳过 {}: {}", prop, rs.getErrorMessage());
            }
        } catch (Exception e) {
            log.debug("schema 升级异常 {}: {}", prop, e.getMessage());
        }
    }
}
