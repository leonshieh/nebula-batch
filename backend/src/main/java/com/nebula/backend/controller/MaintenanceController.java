package com.nebula.backend.controller;

import com.nebula.backend.dto.EdgeRequest;
import com.nebula.backend.dto.NodeRequest;
import com.nebula.backend.service.MaintenanceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 链路节点 / 路径维护接口。
 *
 * 提供节点（job/project/file）与路径（BELONGS_TO/DEPENDS_ON_JOB/INPUT_FILE/OUTPUT_FILE）
 * 的增删改查与影响预览，基于 NebulaGraph 现有 schema，不修改图库结构。
 */
@Slf4j
@RestController
@RequestMapping("/api/maintenance")
public class MaintenanceController {

    @Autowired
    private MaintenanceService maintenanceService;

    // ---------------- schema 元数据 ----------------

    @GetMapping("/schema")
    public ResponseEntity<Map<String, Object>> getSchema() {
        return ResponseEntity.ok(maintenanceService.getSchema());
    }

    // ---------------- 节点 ----------------

    @GetMapping("/nodes")
    public ResponseEntity<Map<String, Object>> listNodes(
            @RequestParam String type,
            @RequestParam(required = false) String project,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok(maintenanceService.listNodes(type, project, keyword, page, pageSize));
    }

    @GetMapping("/nodes/options")
    public ResponseEntity<List<Map<String, Object>>> nodeOptions(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String type) {
        return ResponseEntity.ok(maintenanceService.getNodeOptions(keyword, type));
    }

    @GetMapping("/nodes/{type}/{vid}/impact")
    public ResponseEntity<Map<String, Object>> nodeImpact(
            @PathVariable String type, @PathVariable String vid) {
        return ResponseEntity.ok(maintenanceService.getNodeImpact(type, vid));
    }

    @GetMapping("/nodes/{type}/{vid}")
    public ResponseEntity<Map<String, Object>> getNode(
            @PathVariable String type, @PathVariable String vid) {
        Map<String, Object> node = maintenanceService.getNode(type, vid);
        return node == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(node);
    }

    @PostMapping("/nodes")
    public ResponseEntity<Map<String, Object>> createNode(@RequestBody NodeRequest request) {
        return ResponseEntity.ok(maintenanceService.createNode(request));
    }

    @PutMapping("/nodes/{type}/{vid}")
    public ResponseEntity<Map<String, Object>> updateNode(
            @PathVariable String type, @PathVariable String vid,
            @RequestBody Map<String, String> properties) {
        return ResponseEntity.ok(maintenanceService.updateNode(type, vid, properties));
    }

    @DeleteMapping("/nodes/{type}/{vid}")
    public ResponseEntity<Map<String, Object>> deleteNode(
            @PathVariable String type, @PathVariable String vid) {
        return ResponseEntity.ok(maintenanceService.deleteNode(type, vid));
    }

    // ---------------- 路径（边） ----------------

    @GetMapping("/edges")
    public ResponseEntity<Map<String, Object>> listEdges(
            @RequestParam String type,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String target,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok(maintenanceService.listEdges(type, source, target, page, pageSize));
    }

    @GetMapping("/edges/{type}/{source}/{target}")
    public ResponseEntity<Map<String, Object>> getEdge(
            @PathVariable String type, @PathVariable String source, @PathVariable String target) {
        Map<String, Object> edge = maintenanceService.getEdge(type, source, target);
        return edge == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(edge);
    }

    @PostMapping("/edges")
    public ResponseEntity<Map<String, Object>> createEdge(@RequestBody EdgeRequest request) {
        return ResponseEntity.ok(maintenanceService.createEdge(request));
    }

    @PutMapping("/edges/{type}/{source}/{target}")
    public ResponseEntity<Map<String, Object>> updateEdge(
            @PathVariable String type, @PathVariable String source, @PathVariable String target,
            @RequestBody Map<String, String> properties) {
        return ResponseEntity.ok(maintenanceService.updateEdge(type, source, target, properties));
    }

    @DeleteMapping("/edges/{type}/{source}/{target}")
    public ResponseEntity<Map<String, Object>> deleteEdge(
            @PathVariable String type, @PathVariable String source, @PathVariable String target) {
        return ResponseEntity.ok(maintenanceService.deleteEdge(type, source, target));
    }
}
