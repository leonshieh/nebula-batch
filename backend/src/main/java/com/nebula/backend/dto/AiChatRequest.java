package com.nebula.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/** AI 对话请求 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiChatRequest {

    /** 本轮提问 */
    private String message;

    /** 历史消息，元素形如 {"role":"user","content":"..."} */
    private List<Map<String, String>> history;
}
