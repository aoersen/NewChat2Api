package com.chat2api.backend.service;

import com.chat2api.backend.domain.AccountEntity;
import com.chat2api.backend.domain.ProviderEntity;
import com.chat2api.backend.proxy.QwenAiProtocol;
import com.chat2api.backend.repository.AccountRepository;
import com.chat2api.backend.repository.ProviderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class QwenTokenRefreshScheduler {
    private static final Logger log = LoggerFactory.getLogger(QwenTokenRefreshScheduler.class);

    private final ProviderRepository providerRepository;
    private final AccountService accountService;
    private final AccountRepository accountRepository;
    private final QwenAiProtocol protocol = new QwenAiProtocol();

    public QwenTokenRefreshScheduler(ProviderRepository providerRepository, AccountService accountService, AccountRepository accountRepository) {
        this.providerRepository = providerRepository;
        this.accountService = accountService;
        this.accountRepository = accountRepository;
    }

    @Scheduled(cron = "0 1 0 * * *")
    @Transactional
    public void resetDailyUsage() {
        int count = accountRepository.resetAllTodayUsed();
        log.info("Reset todayUsed for {} accounts", count);
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void refreshAllQwenTokens() {
        log.info("Starting scheduled Qwen token refresh...");
        int refreshed = 0;
        int skipped = 0;
        int failed = 0;

        List<ProviderEntity> qwenProviders = providerRepository.findByVendor("qwen-ai");
        for (ProviderEntity provider : qwenProviders) {
            if (!provider.isEnabled()) continue;

            List<AccountEntity> accounts = accountService.listByProvider(provider.getId());
            for (AccountEntity account : accounts) {
                if (!accountService.available(account)) {
                    skipped++;
                    continue;
                }

                try {
                    Map<String, String> credentials = accountService.credentials(account.getId());
                    String authCookie = protocol.authCookie(credentials);
                    if (authCookie == null || authCookie.isBlank()) {
                        skipped++;
                        continue;
                    }

                    if (!protocol.isJwtExpiringSoon(authCookie, 86400)) {
                        skipped++;
                        continue;
                    }

                    Map<String, Object> result = accountService.refreshQwenToken(account.getId());
                    if (Boolean.TRUE.equals(result.get("success"))) {
                        refreshed++;
                        log.debug("Refreshed Qwen token for account {}", account.getId());
                    } else {
                        failed++;
                        log.warn("Failed to refresh Qwen token for account {}: {}", account.getId(), result.get("error"));
                    }
                } catch (Exception e) {
                    failed++;
                    log.error("Error refreshing Qwen token for account {}", account.getId(), e);
                }
            }
        }

        log.info("Qwen token refresh complete: {} refreshed, {} skipped, {} failed", refreshed, skipped, failed);
    }
}
