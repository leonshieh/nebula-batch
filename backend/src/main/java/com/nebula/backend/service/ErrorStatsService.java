package com.nebula.backend.service;

import com.nebula.backend.dto.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 按子系统维度统计：高频报错类型 Top N + 高频处置方案 Top N，附带周/月时间趋势。
 *
 * <p>纯内存聚合：数据来自 {@link JobErrorSource}（Nebula 图库 job_error 或本地 sqlite job_error），
 * 不额外访问图库。子系统（projectName）由统计层统一回填/兜底（sqlite 数据无子系统信息，兜底为「未知子系统」）。
 * 排序规则：count 倒序，count 相同按名称/文案字典序，保证结果稳定。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErrorStatsService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_WEEKS = 26;
    private static final int MAX_MONTHS = 12;
    private static final int MAX_JOBS_PER_TYPE = 100;

    private final JobErrorSource jobErrorSource;

    public ErrorStatsResponse build(int topN) {
        int n = Math.max(1, Math.min(topN, 50));
        List<String[]> raw = jobErrorSource.getRecords();
        List<JobErrorRecord> all = new ArrayList<>(raw.size());
        for (String[] row : raw) {
            // 约定：[jobName, projectName, errorTime, errorType, solution]
            JobErrorRecord record = JobErrorRecord.builder()
                    .jobName(row[0])
                    .projectName(row[1])
                    .errorTime(row[2])
                    .errorType(row[3])
                    .solution(row[4])
                    .build();
            String project = record.getProjectName() == null || record.getProjectName().isBlank()
                    ? "未知子系统" : record.getProjectName();
            record.setProjectName(project);
            all.add(record);
        }

        Map<String, List<JobErrorRecord>> bySubsystem = new TreeMap<>();
        for (JobErrorRecord record : all) {
            bySubsystem.computeIfAbsent(record.getProjectName(), k -> new ArrayList<>()).add(record);
        }

        List<SubsystemErrorStat> subsystems = new ArrayList<>();
        for (Map.Entry<String, List<JobErrorRecord>> entry : bySubsystem.entrySet()) {
            List<JobErrorRecord> records = entry.getValue();
            int total = records.size();
            int affectedJobs = (int) records.stream()
                    .map(JobErrorRecord::getJobName)
                    .filter(Objects::nonNull)
                    .distinct()
                    .count();

            subsystems.add(SubsystemErrorStat.builder()
                    .subsystem(entry.getKey())
                    .totalRecords(total)
                    .affectedJobs(affectedJobs)
                    .topErrorTypes(buildTopErrorTypes(records, total, n))
                    .topSolutions(buildTopSolutions(records, n))
                    .build());
        }

        int totalJobs = (int) all.stream()
                .map(JobErrorRecord::getJobName)
                .filter(Objects::nonNull)
                .distinct()
                .count();

        List<TrendBucket> weekTrend = buildTrend(all, true);
        List<TrendBucket> monthTrend = buildTrend(all, false);

        log.info("异常统计完成 - 记录数={}, 作业数={}, 子系统数={}, topN={}, 周桶={}, 月桶={}",
                all.size(), totalJobs, subsystems.size(), n, weekTrend.size(), monthTrend.size());

        return ErrorStatsResponse.builder()
                .generatedAt(LocalDateTime.now().format(TS))
                .topN(n)
                .totalRecords(all.size())
                .totalJobs(totalJobs)
                .totalSubsystems(subsystems.size())
                .subsystems(subsystems)
                .weekTrend(weekTrend)
                .monthTrend(monthTrend)
                .build();
    }

    // ------------------------------------------------------------ 报错类型 Top N

    private List<ErrorTypeStat> buildTopErrorTypes(List<JobErrorRecord> records, int total, int topN) {
        Map<String, List<JobErrorRecord>> byType = records.stream()
                .collect(Collectors.groupingBy(
                        r -> r.getErrorType() == null || r.getErrorType().isBlank() ? "未分类" : r.getErrorType()));

        return byType.entrySet().stream()
                .sorted((a, b) -> {
                    int cmp = Integer.compare(b.getValue().size(), a.getValue().size());
                    return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
                })
                .limit(topN)
                .map(e -> {
                    List<JobErrorRecord> typeRecords = e.getValue();
                    JobErrorRecord latest = latestOf(typeRecords);
                    int count = typeRecords.size();
                    return ErrorTypeStat.builder()
                            .errorType(e.getKey())
                            .count(count)
                            .ratio(Math.round(count * 1000.0 / total) / 1000.0)
                            .sampleJob(latest == null ? null : latest.getJobName())
                            .sampleSolution(latest == null ? null : latest.getSolution())
                            .lastErrorTime(latest == null ? null : latest.getErrorTime())
                            .jobs(buildJobRefs(typeRecords))
                            .build();
                })
                .collect(Collectors.toList());
    }

    /** 该类型涉及的作业（去重，保留每个作业最近一次报错时间，按时间倒序） */
    private List<ErrorJobRef> buildJobRefs(List<JobErrorRecord> records) {
        Map<String, JobErrorRecord> latestByJob = new LinkedHashMap<>();
        for (JobErrorRecord r : records) {
            if (r.getJobName() == null || r.getJobName().isEmpty()) {
                continue;
            }
            JobErrorRecord current = latestByJob.get(r.getJobName());
            if (current == null || compareTime(r.getErrorTime(), current.getErrorTime()) > 0) {
                latestByJob.put(r.getJobName(), r);
            }
        }
        return latestByJob.values().stream()
                .sorted((a, b) -> compareTime(b.getErrorTime(), a.getErrorTime()))
                .limit(MAX_JOBS_PER_TYPE)
                .map(r -> ErrorJobRef.builder()
                        .jobName(r.getJobName())
                        .projectName(r.getProjectName())
                        .lastErrorTime(r.getErrorTime())
                        .build())
                .collect(Collectors.toList());
    }

    // ------------------------------------------------------------ 处置方案 Top N

    private List<SolutionStat> buildTopSolutions(List<JobErrorRecord> records, int topN) {
        Map<String, List<JobErrorRecord>> bySolution = records.stream()
                .filter(r -> r.getSolution() != null && !r.getSolution().isBlank())
                .collect(Collectors.groupingBy(JobErrorRecord::getSolution));

        return bySolution.entrySet().stream()
                .sorted((a, b) -> {
                    int cmp = Integer.compare(b.getValue().size(), a.getValue().size());
                    return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
                })
                .limit(topN)
                .map(e -> {
                    JobErrorRecord latest = latestOf(e.getValue());
                    return SolutionStat.builder()
                            .solution(e.getKey())
                            .count(e.getValue().size())
                            .sampleJob(latest == null ? null : latest.getJobName())
                            .errorType(latest == null ? null : latest.getErrorType())
                            .lastErrorTime(latest == null ? null : latest.getErrorTime())
                            .build();
                })
                .collect(Collectors.toList());
    }

    // ------------------------------------------------------------ 时间趋势

    /**
     * 生成周/月趋势：覆盖从最早到最晚记录的完整区间（空桶补 0），并截断到最近 N 个桶。
     */
    private List<TrendBucket> buildTrend(List<JobErrorRecord> records, boolean weekly) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> subCounts = new LinkedHashMap<>();
        LocalDate min = null;
        LocalDate max = null;

        for (JobErrorRecord r : records) {
            LocalDate date = parseDate(r.getErrorTime());
            if (date == null) {
                continue;
            }
            String key = weekly ? weekKey(date) : monthKey(date);
            String subsystem = r.getProjectName() == null || r.getProjectName().isBlank()
                    ? "未知子系统" : r.getProjectName();

            totals.merge(key, 1, Integer::sum);
            subCounts.computeIfAbsent(key, k -> new LinkedHashMap<>())
                    .merge(subsystem, 1, Integer::sum);

            if (min == null || date.isBefore(min)) {
                min = date;
            }
            if (max == null || date.isAfter(max)) {
                max = date;
            }
        }

        if (min == null) {
            return new ArrayList<>();
        }

        List<TrendBucket> buckets = new ArrayList<>();
        LocalDate cursor = weekly
                ? min.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                : min.withDayOfMonth(1);

        while (!cursor.isAfter(max)) {
            String key = weekly ? weekKey(cursor) : monthKey(cursor);
            buckets.add(TrendBucket.builder()
                    .key(key)
                    .label(weekly
                            ? "W" + String.format("%02d", cursor.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
                            : key)
                    .count(totals.getOrDefault(key, 0))
                    .bySubsystem(subCounts.getOrDefault(key, new LinkedHashMap<>()))
                    .build());
            cursor = weekly ? cursor.plusWeeks(1) : cursor.plusMonths(1);
        }

        int limit = weekly ? MAX_WEEKS : MAX_MONTHS;
        if (buckets.size() > limit) {
            return new ArrayList<>(buckets.subList(buckets.size() - limit, buckets.size()));
        }
        return buckets;
    }

    private String weekKey(LocalDate date) {
        return String.format("%d-W%02d",
                date.get(IsoFields.WEEK_BASED_YEAR),
                date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }

    private String monthKey(LocalDate date) {
        return String.format("%d-%02d", date.getYear(), date.getMonthValue());
    }

    // ------------------------------------------------------------ 工具

    private LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim();
        try {
            return LocalDateTime.parse(value, TS).toLocalDate();
        } catch (Exception ignored) {
            // 兼容只有日期的写法
        }
        try {
            return LocalDate.parse(value);
        } catch (Exception ignored) {
            return null;
        }
    }

    private JobErrorRecord latestOf(List<JobErrorRecord> records) {
        return records.stream()
                .max(Comparator.comparing(r -> r.getErrorTime() == null ? "" : r.getErrorTime()))
                .orElse(null);
    }

    private int compareTime(String a, String b) {
        return (a == null ? "" : a).compareTo(b == null ? "" : b);
    }
}
