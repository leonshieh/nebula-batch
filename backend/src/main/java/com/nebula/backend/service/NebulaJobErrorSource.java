package com.nebula.backend.service;

import com.nebula.backend.dto.JobErrorRecord;

import java.util.ArrayList;
import java.util.List;

/**
 * 异常记录数据源（NebulaGraph 图库标签 job_error）。
 *
 * <p>复用 NebulaService.fetchAllErrorRecords()（含按作业名回填子系统 projectName），
 * 映射为 {@link JobErrorSource} 约定的 5 元数组。
 */
public class NebulaJobErrorSource implements JobErrorSource {

    private final NebulaService nebulaService;

    public NebulaJobErrorSource(NebulaService nebulaService) {
        this.nebulaService = nebulaService;
    }

    @Override
    public List<String[]> getRecords() {
        List<JobErrorRecord> records = nebulaService.fetchAllErrorRecords();
        List<String[]> result = new ArrayList<>(records.size());
        for (JobErrorRecord record : records) {
            result.add(new String[]{
                    record.getJobName(),
                    record.getProjectName(),
                    record.getErrorTime(),
                    record.getErrorType(),
                    record.getSolution()
            });
        }
        return result;
    }
}
