package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 文件检索请求。
 *
 * 修复：Lombok @Builder 会忽略字段初始值，必须显式 @Builder.Default，
 * 否则 builder 出来的对象 page/pageSize 为 0、sortBy/sortOrder 为 null，
 * /api/files/export/csv 里 sortFiles() 的 sortBy.toLowerCase() 直接 NPE（500）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileSearchRequest {

    private String fileName;

    private String projectName;

    private String fileCategory;

    @Builder.Default
    private int page = 1;

    @Builder.Default
    private int pageSize = 20;

    @Builder.Default
    private String sortBy = "fileName";

    @Builder.Default
    private String sortOrder = "asc";

    public int getOffset() {
        return (page - 1) * pageSize;
    }
}
