package com.chat2api.backend.web;

import com.chat2api.backend.domain.AccountEntity;
import com.chat2api.backend.domain.ProviderEntity;
import com.chat2api.backend.repository.AccountRepository;
import com.chat2api.backend.repository.ProviderRepository;
import com.chat2api.backend.service.AccountService;
import com.chat2api.backend.service.ProviderMaintenanceService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/providers")
public class ProviderController {
    private final ProviderRepository providerRepository;
    private final AccountRepository accountRepository;
    private final AccountService accountService;
    private final ProviderMaintenanceService providerMaintenanceService;

    public ProviderController(ProviderRepository providerRepository, AccountRepository accountRepository, AccountService accountService, ProviderMaintenanceService providerMaintenanceService) {
        this.providerRepository = providerRepository;
        this.accountRepository = accountRepository;
        this.accountService = accountService;
        this.providerMaintenanceService = providerMaintenanceService;
    }

    @GetMapping
    public ApiResponse<List<ProviderEntity>> list() {
        return ApiResponse.ok(providerRepository.findAll());
    }

    @GetMapping("/account-counts")
    public ApiResponse<Map<String, Long>> accountCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        accountRepository.countGroupedByProviderId().forEach(row -> counts.put((String) row[0], (Long) row[1]));
        return ApiResponse.ok(counts);
    }

    @PostMapping
    public ApiResponse<ProviderEntity> create(@RequestBody ProviderEntity provider) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Provider creation is disabled in admin console");
    }

    @PutMapping("/{id}")
    public ApiResponse<ProviderEntity> update(@PathVariable String id, @RequestBody ProviderEntity input) {
        ProviderEntity provider = providerRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Provider not found: " + id));
        provider.setName(input.getName());
        provider.setVendor(input.getVendor());
        provider.setAuthType(input.getAuthType());
        provider.setApiEndpoint(input.getApiEndpoint());
        provider.setChatPath(input.getChatPath());
        provider.setHeaders(input.getHeaders() == null ? new LinkedHashMap<>() : input.getHeaders());
        provider.setEnabled(input.isEnabled());
        provider.setDescription(input.getDescription());
        provider.setSupportedModels(input.getSupportedModels());
        provider.setModelMappings(input.getModelMappings() == null ? new LinkedHashMap<>() : input.getModelMappings());
        provider.setCredentialFields(input.getCredentialFields() == null ? new LinkedHashMap<>() : input.getCredentialFields());
        provider.setSettings(input.getSettings() == null ? new LinkedHashMap<>() : input.getSettings());
        provider.setUpdatedAt(Instant.now());
        return ApiResponse.ok(providerRepository.save(provider));
    }

    @PostMapping("/{id}/status")
    public ApiResponse<Map<String, Object>> checkStatus(@PathVariable String id) {
        ProviderEntity provider = providerRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Provider not found: " + id));
        provider.setStatus(provider.isEnabled() ? "active" : "disabled");
        provider.setLastStatusCheck(Instant.now());
        providerRepository.save(provider);
        return ApiResponse.ok(Map.of("id", id, "status", provider.getStatus(), "checkedAt", provider.getLastStatusCheck().toString()));
    }

    @PostMapping("/{id}/models/refresh")
    public ApiResponse<ProviderEntity> refreshModels(@PathVariable String id) {
        return ApiResponse.ok(providerMaintenanceService.refreshModels(id));
    }

    @PostMapping("/{id}/clear-chats")
    public ApiResponse<Map<String, Object>> clearChats(@PathVariable String id) {
        return ApiResponse.ok(providerMaintenanceService.clearChats(id));
    }

    @PostMapping("/{id}/refresh-tokens")
    public ApiResponse<Map<String, Object>> refreshTokens(@PathVariable String id) {
        java.util.List<AccountEntity> accounts = accountRepository.findByProviderId(id);
        java.util.List<Map<String, Object>> results = new java.util.ArrayList<>();
        int successCount = 0;
        int failCount = 0;
        for (AccountEntity account : accounts) {
            Map<String, Object> result = accountService.refreshQwenToken(account.getId());
            results.add(result);
            if (Boolean.TRUE.equals(result.get("success"))) {
                successCount++;
            } else {
                failCount++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", accounts.size());
        summary.put("success", successCount);
        summary.put("failed", failCount);
        summary.put("results", results);
        return ApiResponse.ok(summary);
    }

    @GetMapping("/{id}/credits")
    public ApiResponse<Map<String, Object>> credits(@PathVariable String id) {
        return ApiResponse.ok(providerMaintenanceService.credits(id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        providerRepository.deleteById(id);
        return ApiResponse.ok(Map.of("deleted", true));
    }
}
