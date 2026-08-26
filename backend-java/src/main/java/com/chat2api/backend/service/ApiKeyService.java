package com.chat2api.backend.service;

import com.chat2api.backend.domain.ApiKeyEntity;
import com.chat2api.backend.proxy.QwenAiProtocol;
import com.chat2api.backend.repository.ApiKeyRepository;
import com.chat2api.backend.repository.ProviderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class ApiKeyService {
    private static final String PROVIDER_PERMISSION_PREFIX = "provider:";
    private static final long RPM_WINDOW_SECONDS = 60;
    private final ApiKeyRepository apiKeyRepository;
    private final ProviderRepository providerRepository;
    private final IdService idService;
    private final Map<String, RpmBucket> rpmBuckets = new ConcurrentHashMap<>();

    public ApiKeyService(ApiKeyRepository apiKeyRepository, ProviderRepository providerRepository, IdService idService) {
        this.apiKeyRepository = apiKeyRepository;
        this.providerRepository = providerRepository;
        this.idService = idService;
    }

    public List<ApiKeyEntity> list() {
        return apiKeyRepository.findAll();
    }

    public boolean hasKeys() {
        return apiKeyRepository.count() > 0;
    }

    public ApiKeyEntity create(String name, String description, Object allowedModels, Integer rpmLimit) {
        ApiKeyEntity entity = new ApiKeyEntity();
        entity.setId(idService.id("key"));
        entity.setName(name);
        entity.setDescription(description);
        entity.setKeyValue(idService.secret("c2a"));
        entity.setAllowedModels(normalizeAllowedModels(allowedModels));
        entity.setRpmLimit(rpmLimit != null ? rpmLimit : 50);
        return apiKeyRepository.save(entity);
    }

    @Transactional
    public Optional<ApiKeyEntity> verify(String key) {
        Optional<ApiKeyEntity> apiKey = apiKeyRepository.findByKeyValueAndEnabledTrue(key);
        if (apiKey.isEmpty()) {
            return Optional.empty();
        }
        ApiKeyEntity entity = apiKey.get();
        if (entity.getRpmLimit() != null && entity.getRpmLimit() > 0) {
            if (!checkRpm(entity.getKeyValue(), entity.getRpmLimit())) {
                return Optional.empty();
            }
        }
        entity.setUsageCount(entity.getUsageCount() + 1);
        entity.setLastUsedAt(Instant.now());
        apiKeyRepository.save(entity);
        return apiKey;
    }

    public ApiKeyEntity update(String id, Map<String, Object> request) {
        ApiKeyEntity entity = apiKeyRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("API key not found: " + id));
        if (request.containsKey("enabled")) {
            entity.setEnabled(Boolean.parseBoolean(String.valueOf(request.get("enabled"))));
        }
        if (request.containsKey("name") && request.get("name") != null) {
            entity.setName(String.valueOf(request.get("name")));
        }
        if (request.containsKey("description")) {
            entity.setDescription(request.get("description") == null ? null : String.valueOf(request.get("description")));
        }
        if (request.containsKey("allowedModels")) {
            entity.setAllowedModels(normalizeAllowedModels(request.get("allowedModels")));
        }
        if (request.containsKey("rpmLimit")) {
            Object rpmVal = request.get("rpmLimit");
            entity.setRpmLimit(rpmVal == null ? null : Integer.valueOf(String.valueOf(rpmVal)));
        }
        return apiKeyRepository.save(entity);
    }

    public boolean isModelAllowed(ApiKeyEntity apiKey, String model) {
        if (apiKey == null || apiKey.getAllowedModels() == null || apiKey.getAllowedModels().isEmpty()) {
            return true;
        }
        if (model == null || model.isBlank()) {
            return false;
        }
        String normalizedModel = model.trim().toLowerCase(Locale.ROOT);
        final String resolvedModel;
        String aliasResolved = QwenAiProtocol.resolveAlias(normalizedModel);
        resolvedModel = aliasResolved != null ? aliasResolved : normalizedModel;
        return apiKey.getAllowedModels().stream().anyMatch(allowed -> {
            String normalizedAllowed = allowed == null ? "" : allowed.trim().toLowerCase(Locale.ROOT);
            if (normalizedAllowed.isEmpty() || "all".equals(normalizedAllowed)) {
                return true;
            }
            if (normalizedAllowed.startsWith(PROVIDER_PERMISSION_PREFIX)) {
                String providerId = allowed.trim().substring(PROVIDER_PERMISSION_PREFIX.length());
                return providerRepository.findById(providerId)
                        .map(provider -> provider.getSupportedModels().stream().anyMatch(providerModel ->
                                providerModel.equalsIgnoreCase(model.trim()) || providerModel.equalsIgnoreCase(resolvedModel)))
                        .orElse(false);
            }
            if (normalizedAllowed.endsWith("*")) {
                return normalizedModel.startsWith(normalizedAllowed.substring(0, normalizedAllowed.length() - 1));
            }
            String resolvedAllowed = QwenAiProtocol.resolveAlias(normalizedAllowed);
            if (resolvedAllowed == null) resolvedAllowed = normalizedAllowed;
            return normalizedAllowed.equals(normalizedModel) || resolvedAllowed.equals(resolvedModel);
        });
    }

    private List<String> normalizeAllowedModels(Object value) {
        if (!(value instanceof Collection<?> collection)) {
            return List.of();
        }
        Set<String> models = new LinkedHashSet<>();
        for (Object item : collection) {
            if (item == null) {
                continue;
            }
            String model = String.valueOf(item).trim();
            if (model.isEmpty()) {
                continue;
            }
            if ("all".equalsIgnoreCase(model)) {
                return List.of();
            }
            models.add(model);
        }
        return List.copyOf(models);
    }

    public void delete(String id) {
        apiKeyRepository.deleteById(id);
    }

    private boolean checkRpm(String keyValue, int limit) {
        long now = Instant.now().getEpochSecond();
        long windowStart = now - now % RPM_WINDOW_SECONDS;
        String bucketKey = keyValue + ":" + windowStart;
        RpmBucket bucket = rpmBuckets.computeIfAbsent(bucketKey, k -> new RpmBucket(windowStart));
        rpmBuckets.entrySet().removeIf(e -> e.getValue().windowStart < windowStart - RPM_WINDOW_SECONDS);
        return bucket.count.incrementAndGet() <= limit;
    }

    private record RpmBucket(long windowStart, AtomicInteger count) {
        RpmBucket(long windowStart) {
            this(windowStart, new AtomicInteger());
        }
    }
}
