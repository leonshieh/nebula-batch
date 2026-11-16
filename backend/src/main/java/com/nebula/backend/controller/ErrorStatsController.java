package com.nebula.backend.controller;

import com.nebula.backend.dto.ErrorStatsResponse;
import com.nebula.backend.service.ErrorStatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 异常统计：按子系统维度聚合「高频报错类型」与「高频处置方案」。
 */
@Slf4j
@RestController
@RequestMapping("/api/errors")
@RequiredArgsConstructor
public class ErrorStatsController {

    private final ErrorStatsService errorStatsService;

    /**
     * @param topN 每个子系统返回的 Top N（默认 5，最大 50）
     */
    @GetMapping("/stats")
    public ErrorStatsResponse stats(@RequestParam(defaultValue = "5") int topN) {
        log.info("异常统计查询: topN={}", topN);
        return errorStatsService.build(topN);
    }
}
