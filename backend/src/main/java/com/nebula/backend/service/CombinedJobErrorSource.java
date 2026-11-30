package com.nebula.backend.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同时读取 Nebula 与本地 sqlite 两条来源的合并数据源（job_error.source=both）。
 *
 * <p>按 VID（作业名#报错时间）去重：Nebula 记录优先，sqlite 记录仅补充未在 Nebula 出现的记录。
 */
public class CombinedJobErrorSource implements JobErrorSource {

    private final JobErrorSource nebulaSource;
    private final JobErrorSource sqliteSource;

    public CombinedJobErrorSource(JobErrorSource nebulaSource, JobErrorSource sqliteSource) {
        this.nebulaSource = nebulaSource;
        this.sqliteSource = sqliteSource;
    }

    @Override
    public List<String[]> getRecords() {
        Map<String, String[]> seen = new LinkedHashMap<>();
        for (String[] row : nebulaSource.getRecords()) {
            seen.put(vidOf(row), row);
        }
        for (String[] row : sqliteSource.getRecords()) {
            String key = vidOf(row);
            if (!seen.containsKey(key)) {
                seen.put(key, row);
            }
        }
        return new ArrayList<>(seen.values());
    }

    /** VID = jobName#errorTime（row[0]=jobName, row[2]=errorTime）。 */
    private String vidOf(String[] row) {
        return row[0] + "#" + row[2];
    }
}
