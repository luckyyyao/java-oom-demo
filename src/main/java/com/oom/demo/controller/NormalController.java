package com.oom.demo.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class NormalController {

    private static final Logger log = LoggerFactory.getLogger(NormalController.class);

    @GetMapping("/api/normal")
    public Map<String, Object> normal() {
        log.info("[NormalController] 收到请求: GET /api/normal");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("timestamp", Instant.now().toString());
        log.info("[NormalController] 响应结果: {}", result);
        return result;
    }
}
