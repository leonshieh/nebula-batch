package com.nebula.backend.service;

import java.util.List;

/**
 * 「异常处理记录（job_error）」数据来源抽象。
 *
 * <p>异常统计（ErrorStatsService）不直接耦合图库，统一通过本接口读取 job_error 记录，
 * 以便把本地 sqlite 迁移的数据（{@code batch-job/data/job_error.sqlite}）接入「链路异常统计」界面。
 *
 * <p>约定：每行返回数组顺序固定为 {@code [jobName, projectName, errorTime, errorType, solution]}：
 * <ul>
 *   <li>jobName：作业名；projectName：所属子系统（Nebula 路径由 NebulaService 回填，sqlite 路径为空）；</li>
 *   <li>errorTime：报错时间；errorType：报错类型；solution：处理方式。</li>
 * </ul>
 * 子系统（projectName）由统计层统一回填/兜底（sqlite 数据无子系统信息，兜底为「未知子系统」）。
 */
public interface JobErrorSource {

    /** 读取全部 job_error 记录（全量，不按子系统过滤）。 */
    List<String[]> getRecords();
}
