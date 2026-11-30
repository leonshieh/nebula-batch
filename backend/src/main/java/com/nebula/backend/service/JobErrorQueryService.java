package com.nebula.backend.service;

import com.nebula.backend.dto.JobErrorRecord;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 链路溯源用：按作业名从统一数据源（{@link JobErrorSource}：Nebula + sqlite）查询异常处理记录。
 *
 * <p>与「异常统计」共用同一数据源，保证两处看到的 job_error 数据一致；
 * 返回按报错时间倒序。
 */
@Service
public class JobErrorQueryService {

    private final JobErrorSource jobErrorSource;

    public JobErrorQueryService(JobErrorSource jobErrorSource) {
        this.jobErrorSource = jobErrorSource;
    }

    public List<JobErrorRecord> findByJobNames(Collection<String> jobNames) {
        Set<String> names = (jobNames == null) ? Collections.emptySet()
                : jobNames.stream()
                        .filter(n -> n != null && !n.isBlank())
                        .collect(Collectors.toSet());
        if (names.isEmpty()) {
            return new ArrayList<>();
        }

        List<JobErrorRecord> result = new ArrayList<>();
        for (String[] row : jobErrorSource.getRecords()) {
            if (row == null || row.length < 5) {
                continue;
            }
            String jobName = row[0];
            if (jobName == null || !names.contains(jobName)) {
                continue;
            }
            result.add(JobErrorRecord.builder()
                    .jobName(jobName)
                    .projectName(row[1])
                    .errorTime(row[2])
                    .errorType(row[3])
                    .solution(row[4])
                    .build());
        }

        result.sort(Comparator.comparing(
                (JobErrorRecord r) -> r.getErrorTime() == null ? "" : r.getErrorTime()).reversed());
        return result;
    }
}
