package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileSearchResponse {

    private List<FileInfo> files;
    private long total;
    private int page;
    private int pageSize;
    private int totalPages;
}
