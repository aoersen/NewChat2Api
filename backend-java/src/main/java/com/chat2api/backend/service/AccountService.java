package com.chat2api.backend.service;

import com.chat2api.backend.domain.AccountCredentialEntity;
import com.chat2api.backend.domain.AccountEntity;
import com.chat2api.backend.domain.AccountStatus;
import com.chat2api.backend.domain.ProviderEntity;
import com.chat2api.backend.repository.AccountCredentialRepository;
import com.chat2api.backend.repository.AccountRepository;
import com.chat2api.backend.repository.ProviderRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AccountService {
    private static final TypeReference<Map<String, String>> CREDENTIAL_TYPE = new TypeReference<>() {};
    private final AccountRepository accountRepository;
    private final AccountCredentialRepository credentialRepository;
    private final ProviderRepository providerRepository;
    private final EncryptionService encryptionService;
    private final IdService idService;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    public AccountService(AccountRepository accountRepository, AccountCredentialRepository credentialRepository, ProviderRepository providerRepository, EncryptionService encryptionService, IdService idService, ObjectMapper objectMapper, RestTemplate restTemplate) {
        this.accountRepository = accountRepository;
        this.credentialRepository = credentialRepository;
        this.providerRepository = providerRepository;
        this.encryptionService = encryptionService;
        this.idService = idService;
        this.objectMapper = objectMapper;
        this.restTemplate = restTemplate;
    }

    public List<AccountEntity> list() {
        return accountRepository.findAll();
    }

    public List<AccountEntity> listByProvider(String providerId) {
        return accountRepository.findByProviderId(providerId);
    }

    public Page<AccountEntity> pageByProvider(String providerId, String search, Pageable pageable) {
        if (search != null && !search.isBlank()) {
            return accountRepository.searchByProviderId(providerId, search, pageable);
        }
        return accountRepository.findByProviderId(providerId, pageable);
    }

    public AccountEntity get(String id) {
        return accountRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Account not found: " + id));
    }

    @Transactional
    public AccountEntity create(String providerId, String name, String email, Map<String, String> credentials, Long dailyLimit) {
        if (email != null && !email.isBlank()) {
            AccountEntity existing = accountRepository.findByProviderIdAndEmail(providerId, email).orElse(null);
            if (existing != null) {
                existing.setName(name);
                existing.setDailyLimit(dailyLimit);
                existing.setStatus(AccountStatus.ACTIVE);
                existing.setErrorMessage(null);
                existing.setUpdatedAt(Instant.now());
                AccountEntity saved = accountRepository.save(existing);
                saveCredentials(saved.getId(), credentials);
                return saved;
            }
        }
        AccountEntity account = new AccountEntity();
        account.setId(idService.id("acct"));
        account.setProviderId(providerId);
        account.setName(name);
        account.setEmail(email);
        account.setDailyLimit(dailyLimit);
        account.setStatus(resolveDefaultStatus(providerId));
        account.setLastUsed(Instant.now());
        AccountEntity saved = accountRepository.save(account);
        saveCredentials(saved.getId(), credentials);
        return saved;
    }

    @Transactional
    public AccountEntity update(String id, Map<String, Object> updates) {
        AccountEntity account = get(id);
        if (updates.containsKey("name")) account.setName((String) updates.get("name"));
        if (updates.containsKey("email")) account.setEmail((String) updates.get("email"));
        if (updates.containsKey("status")) account.setStatus(AccountStatus.valueOf(String.valueOf(updates.get("status")).toUpperCase()));
        if (updates.containsKey("dailyLimit")) account.setDailyLimit(updates.get("dailyLimit") == null ? null : Long.valueOf(String.valueOf(updates.get("dailyLimit"))));
        if (updates.containsKey("credentials")) saveCredentials(id, castCredentials(updates.get("credentials")));
        account.setUpdatedAt(Instant.now());
        return accountRepository.save(account);
    }

    @Transactional
    public void delete(String id) {
        credentialRepository.deleteById(id);
        accountRepository.deleteById(id);
    }

    public Map<String, String> credentials(String accountId) {
        return credentialRepository.findById(accountId)
                .map(entity -> {
                    try {
                        return objectMapper.readValue(encryptionService.decrypt(entity.getEncryptedCredentials()), CREDENTIAL_TYPE);
                    } catch (Exception error) {
                        throw new IllegalStateException("Failed to read credentials", error);
                    }
                })
                .orElseGet(LinkedHashMap::new);
    }

    @Transactional
    public void touchSuccess(String accountId) {
        accountRepository.incrementUsage(accountId, Instant.now());
    }

    private AccountStatus resolveDefaultStatus(String providerId) {
        ProviderEntity provider = providerRepository.findById(providerId).orElse(null);
        if (provider != null && provider.getSettings() != null) {
            Object ds = provider.getSettings().get("defaultAccountStatus");
            if ("INACTIVE".equalsIgnoreCase(String.valueOf(ds))) {
                return AccountStatus.INACTIVE;
            }
        }
        return AccountStatus.ACTIVE;
    }

    public boolean available(AccountEntity account) {
        return account.getStatus() == AccountStatus.ACTIVE && (account.getDailyLimit() == null || account.getTodayUsed() < account.getDailyLimit());
    }

    @Transactional
    public Map<String, Object> refreshQwenToken(String accountId) {
        Map<String, String> credentials = credentials(accountId);
        if (credentials.isEmpty()) {
            return Map.of("accountId", accountId, "success", false, "error", "credentials_missing");
        }
        String cookie = credentials.containsKey("cookie") ? credentials.get("cookie")
                : credentials.containsKey("cookies") ? credentials.get("cookies")
                : null;
        String token = credentials.containsKey("token") ? credentials.get("token")
                : credentials.containsKey("accessToken") ? credentials.get("accessToken")
                : credentials.containsKey("apiKey") ? credentials.get("apiKey")
                : null;
        if ((cookie == null || cookie.isBlank()) && (token == null || token.isBlank())) {
            return Map.of("accountId", accountId, "success", false, "error", "no_cookie_or_token");
        }
        try {
            String authCookie = cookie != null && !cookie.isBlank() ? cookie : "token=" + token.replaceFirst("(?i)^Bearer\\s+", "");
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.set("Accept", "application/json, text/plain, */*");
            headers.set("Referer", "https://chat.qwen.ai/");
            headers.set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/147.0.0.0 Safari/537.36 Edg/147.0.0.0");
            headers.set("source", "web");
            headers.set("bx-v", "2.5.36");
            headers.set("Version", "0.2.64");
            headers.set("X-Request-Id", java.util.UUID.randomUUID().toString());
            headers.set("Timezone", "Wed Jun 17 2026 17:53:00 GMT+0800");
            headers.set(org.springframework.http.HttpHeaders.COOKIE, authCookie);
            org.springframework.http.ResponseEntity<String> response = restTemplate.exchange(
                    java.net.URI.create("https://chat.qwen.ai/api/v1/auths/"),
                    org.springframework.http.HttpMethod.GET,
                    new org.springframework.http.HttpEntity<>(null, headers),
                    String.class
            );
            if (!response.getStatusCode().is2xxSuccessful()) {
                return Map.of("accountId", accountId, "success", false, "error", "http_" + response.getStatusCode().value());
            }
            String newToken = null;
            java.util.List<String> setCookies = response.getHeaders().get(org.springframework.http.HttpHeaders.SET_COOKIE);
            if (setCookies != null) {
                for (String sc : setCookies) {
                    if (sc.startsWith("token=")) {
                        int semi = sc.indexOf(';');
                        newToken = semi > 0 ? sc.substring(0, semi) : sc;
                        break;
                    }
                }
            }
            if (newToken == null || newToken.isBlank()) {
                return Map.of("accountId", accountId, "success", false, "error", "no_token_in_response");
            }
            String jwtValue = newToken.substring(6);
            if (cookie != null && !cookie.isBlank()) {
                String refreshedCookie = replaceCookieToken(cookie, jwtValue);
                credentials.put("cookie", refreshedCookie);
                credentials.remove("cookies");
            }
            if (token != null && !token.isBlank()) {
                credentials.put("token", jwtValue);
            }
            saveCredentials(accountId, credentials);
            AccountEntity account = get(accountId);
            account.setStatus(AccountStatus.ACTIVE);
            account.setErrorMessage(null);
            account.setUpdatedAt(java.time.Instant.now());
            accountRepository.save(account);
            return Map.of("accountId", accountId, "success", true);
        } catch (Exception error) {
            return Map.of("accountId", accountId, "success", false, "error", error.getMessage());
        }
    }

    private String replaceCookieToken(String cookie, String newJwtValue) {
        StringBuilder result = new StringBuilder();
        for (String part : cookie.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("token=")) {
                if (result.length() > 0) result.append("; ");
                result.append("token=").append(newJwtValue);
            } else {
                if (result.length() > 0) result.append("; ");
                result.append(trimmed);
            }
        }
        return result.toString();
    }

    private void saveCredentials(String accountId, Map<String, String> credentials) {
        try {
            AccountCredentialEntity entity = new AccountCredentialEntity();
            entity.setAccountId(accountId);
            entity.setEncryptedCredentials(encryptionService.encrypt(objectMapper.writeValueAsString(credentials == null ? new LinkedHashMap<>() : credentials)));
            entity.setUpdatedAt(Instant.now());
            credentialRepository.save(entity);
        } catch (Exception error) {
            throw new IllegalStateException("Failed to save credentials", error);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> castCredentials(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, String> result = new LinkedHashMap<>();
            map.forEach((key, val) -> result.put(String.valueOf(key), val == null ? null : String.valueOf(val)));
            return result;
        }
        return new LinkedHashMap<>();
    }
}
