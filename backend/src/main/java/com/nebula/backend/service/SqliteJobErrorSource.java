package com.nebula.backend.service;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 异常记录数据源（本地 sqlite：{@code job_error.sqlite}）。
 *
 * <p>读取 job_error 表，映射为 {@link JobErrorSource} 约定的 5 元数组：
 * [jobName, projectName, errorTime, errorType, solution]。
 *
 * <p>sqlite 文件缺失或读取异常时返回空列表（统计层兜底显示空数据），不阻断前端其他功能。
 * 文件由部署挂载进容器（默认 {@code /app/data/job_error.sqlite}），路径可由 {@code job_error.db} 覆盖。
 */
public class SqliteJobErrorSource implements JobErrorSource {

    /** 新表结构：含 project_name（避免统计出现「未知子系统」）。 */
    private static final String SQL =
            "SELECT job_name, project_name, error_time, error_type, solution FROM job_error";

    /** 旧表结构兼容：无 project_name 列。 */
    private static final String SQL_LEGACY =
            "SELECT job_name, error_time, error_type, solution FROM job_error";

    private final String dbPath;

    public SqliteJobErrorSource(String dbPath) {
        this.dbPath = dbPath;
    }

    @Override
    public List<String[]> getRecords() {
        List<String[]> result = new ArrayList<>();
        String url = "jdbc:sqlite:" + dbPath;
        try (Connection conn = DriverManager.getConnection(url)) {
            try {
                return query(conn, SQL);
            } catch (Exception withProjectError) {
                // 旧库没有 project_name 列，降级为旧结构
                return query(conn, SQL_LEGACY);
            }
        } catch (Exception e) {
            // sqlite 文件缺失或读取异常：降级为空列表，不阻断前端
            return result;
        }
    }

    private List<String[]> query(Connection conn, String sql) throws Exception {
        List<String[]> result = new ArrayList<>();
        try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                if (sql.equals(SQL)) {
                    result.add(new String[]{
                            str(rs, "job_name"),
                            str(rs, "project_name"),
                            str(rs, "error_time"),
                            str(rs, "error_type"),
                            str(rs, "solution")
                    });
                } else {
                    result.add(new String[]{
                            str(rs, "job_name"),
                            "", // 旧库无子系统信息
                            str(rs, "error_time"),
                            str(rs, "error_type"),
                            str(rs, "solution")
                    });
                }
            }
        }
        return result;
    }

    private static String str(ResultSet rs, String column) throws Exception {
        String value = rs.getString(column);
        return value == null ? "" : value;
    }
}
