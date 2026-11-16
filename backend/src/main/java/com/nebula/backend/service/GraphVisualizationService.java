package com.nebula.backend.service;

import com.nebula.backend.dto.JobInfo;
import com.nebula.backend.dto.JobTraceResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

@Slf4j
@Service
public class GraphVisualizationService {

    @Autowired
    private NebulaService nebulaService;

    public byte[] generateJobTopologyImage(String jobName, String projectName,
                                            int upstreamMaxLength, int downstreamMaxLength) {
        try {
            JobTraceResponse response = nebulaService.traceJobPaths(jobName, projectName,
                    upstreamMaxLength, downstreamMaxLength);

            return createSimpleImage("Job Topology: " + jobName, 
                    "Upstream Paths: " + response.getUpstreamPathCount() + "\n" +
                    "Downstream Paths: " + response.getDownstreamPathCount());
        } catch (Exception e) {
            log.error("生成作业拓扑图失败: {}", e.getMessage(), e);
            throw new RuntimeException("生成作业拓扑图失败: " + e.getMessage(), e);
        }
    }

    public byte[] generateSubsystemTopologyImage(String projectName) {
        try {
            List<JobInfo> jobs = nebulaService.getAllJobsInSubsystem(projectName);
            Map<String, Object> edgesData = nebulaService.getAllEdgesInSubsystem(projectName);

            List<Map<String, String>> edges = (List<Map<String, String>>) edgesData.get("edges");

            return createSimpleImage("Subsystem Topology: " + projectName,
                    "Jobs: " + jobs.size() + "\n" +
                    "Dependencies: " + edges.size());
        } catch (Exception e) {
            log.error("生成子系统拓扑图失败: {}", e.getMessage(), e);
            throw new RuntimeException("生成子系统拓扑图失败: " + e.getMessage(), e);
        }
    }

    private byte[] createSimpleImage(String title, String content) throws Exception {
        int width = 800;
        int height = 400;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();

        g2d.setColor(Color.WHITE);
        g2d.fillRect(0, 0, width, height);

        g2d.setColor(Color.BLACK);
        
        g2d.setFont(new Font("Arial", Font.BOLD, 20));
        g2d.drawString(title, 50, 50);

        g2d.setFont(new Font("Arial", Font.PLAIN, 14));
        String[] lines = content.split("\n");
        int y = 100;
        for (String line : lines) {
            g2d.drawString(line, 50, y);
            y += 30;
        }

        g2d.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", baos);
        return baos.toByteArray();
    }
}
