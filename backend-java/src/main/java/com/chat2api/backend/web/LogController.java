package com.chat2api.backend.web;

import com.chat2api.backend.domain.RequestLogEntity;
import com.chat2api.backend.service.RequestLogService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/logs")
public class LogController {
    private final RequestLogService requestLogService;

    public LogController(RequestLogService requestLogService) {
        this.requestLogService = requestLogService;
    }

    @GetMapping("/requests")
    public ApiResponse<Map<String, Object>> requestLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String requestType,
            @RequestParam(required = false) String providerId,
            @RequestParam(required = false) Instant startTime,
            @RequestParam(required = false) Instant endTime) {
        if (size > 100) size = 100;
        Page<RequestLogEntity> result = requestLogService.page(
                page, size, search, status, requestType, providerId, startTime, endTime);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("content", result.getContent());
        response.put("totalElements", result.getTotalElements());
        response.put("totalPages", result.getTotalPages());
        response.put("page", result.getNumber());
        response.put("size", result.getSize());
        return ApiResponse.ok(response);
    }

    @GetMapping("/requests/{id}")
    public ApiResponse<Map<String, Object>> requestLogDetail(@PathVariable String id) {
        RequestLogEntity log = requestLogService.getById(id);
        if (log == null) {
            return ApiResponse.fail("NOT_FOUND", "Request log not found");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", log.getId());
        result.put("timestamp", log.getTimestamp());
        result.put("status", log.getStatus());
        result.put("statusCode", log.getStatusCode());
        result.put("method", log.getMethod());
        result.put("url", log.getUrl());
        result.put("model", log.getModel());
        result.put("actualModel", log.getActualModel());
        result.put("providerId", log.getProviderId());
        result.put("accountId", log.getAccountId());
        result.put("latency", log.getLatency());
        result.put("streamRequest", log.isStreamRequest());
        result.put("requestType", log.getRequestType());
        result.put("responseBody", log.getResponseBody());
        result.put("errorMessage", log.getErrorMessage());
        return ApiResponse.ok(result);
    }

    @GetMapping("/statistics")
    public ApiResponse<Map<String, Object>> statistics() {
        return ApiResponse.ok(requestLogService.statistics());
    }

    @GetMapping("/statistics/daily")
    public ApiResponse<List<Map<String, Object>>> dailyStatistics() {
        return ApiResponse.ok(requestLogService.dailyStatistics());
    }

    @DeleteMapping("/requests/before")
    public ApiResponse<Map<String, Object>> deleteBefore(@RequestParam Instant timestamp) {
        int count = requestLogService.deleteByTimeRange(timestamp);
        return ApiResponse.ok(Map.of("deleted", true, "count", count));
    }

    @DeleteMapping("/requests/range")
    public ApiResponse<Map<String, Object>> deleteRange(
            @RequestParam Instant start,
            @RequestParam Instant end) {
        int count = requestLogService.deleteByTimeRange(start, end);
        return ApiResponse.ok(Map.of("deleted", true, "count", count));
    }

    @DeleteMapping("/requests/batch")
    public ApiResponse<Map<String, Object>> deleteBatch(@RequestBody Map<String, List<String>> body) {
        List<String> ids = body.getOrDefault("ids", List.of());
        if (ids.isEmpty()) {
            return ApiResponse.ok(Map.of("deleted", true, "count", 0));
        }
        int count = requestLogService.deleteByIds(ids);
        return ApiResponse.ok(Map.of("deleted", true, "count", count));
    }

    @DeleteMapping("/requests")
    public ApiResponse<Map<String, Object>> deleteAll() {
        requestLogService.deleteAll();
        return ApiResponse.ok(Map.of("deleted", true));
    }
}
