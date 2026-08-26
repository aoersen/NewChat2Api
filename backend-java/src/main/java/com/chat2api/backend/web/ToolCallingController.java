package com.chat2api.backend.web;

import com.chat2api.backend.domain.AppConfigEntity;
import com.chat2api.backend.repository.AppConfigRepository;
import com.chat2api.backend.service.ToolCallingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/tool-calling")
public class ToolCallingController {
    private static final String CONFIG_KEY = "toolCalling";
    private final AppConfigRepository appConfigRepository;
    private final ToolCallingService toolCallingService;

    public ToolCallingController(AppConfigRepository appConfigRepository, ToolCallingService toolCallingService) {
        this.appConfigRepository = appConfigRepository;
        this.toolCallingService = toolCallingService;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> get() {
        return ApiResponse.ok(toolCallingService.config());
    }

    @PostMapping
    public ApiResponse<AppConfigEntity> save(@RequestBody Map<String, Object> request) {
        AppConfigEntity entity = new AppConfigEntity();
        entity.setConfigKey(CONFIG_KEY);
        entity.setConfigValue(String.valueOf(request.getOrDefault("value", toolCallingService.defaultConfigJson())));
        entity.setUpdatedAt(Instant.now());
        return ApiResponse.ok(appConfigRepository.save(entity));
    }
}
