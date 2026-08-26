package com.chat2api.backend.service;

import com.chat2api.backend.domain.RequestLogEntity;
import com.chat2api.backend.repository.AccountRepository;
import com.chat2api.backend.repository.RequestLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.*;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class RequestLogService {
    private final RequestLogRepository requestLogRepository;
    private final AccountRepository accountRepository;
    private final IdService idService;
    private final RedactionService redactionService;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    public RequestLogService(RequestLogRepository requestLogRepository, AccountRepository accountRepository, IdService idService, RedactionService redactionService, ObjectMapper objectMapper) {
        this.requestLogRepository = requestLogRepository;
        this.accountRepository = accountRepository;
        this.idService = idService;
        this.redactionService = redactionService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Page<RequestLogEntity> page(int page, int size, String search, String status, String requestType, String providerId, Instant startTime, Instant endTime) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        // Count query
        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<RequestLogEntity> countRoot = countQuery.from(RequestLogEntity.class);
        List<Predicate> countPreds = buildPredicates(cb, countRoot, search, status, requestType, providerId, startTime, endTime);
        countQuery.select(cb.count(countRoot));
        if (!countPreds.isEmpty()) countQuery.where(countPreds.toArray(new Predicate[0]));
        long total = entityManager.createQuery(countQuery).getSingleResult();

        // Data query — explicitly select non-Lob columns ONLY, skipping requestBody/responseBody
        CriteriaQuery<Tuple> dataQuery = cb.createTupleQuery();
        Root<RequestLogEntity> root = dataQuery.from(RequestLogEntity.class);

        dataQuery.multiselect(
                root.get("id").alias("id"),
                root.get("timestamp").alias("timestamp"),
                root.get("status").alias("status"),
                root.get("statusCode").alias("statusCode"),
                root.get("method").alias("method"),
                root.get("url").alias("url"),
                root.get("model").alias("model"),
                root.get("actualModel").alias("actualModel"),
                root.get("providerId").alias("providerId"),
                root.get("accountId").alias("accountId"),
                root.get("latency").alias("latency"),
                root.get("streamRequest").alias("streamRequest"),
                root.get("requestType").alias("requestType"),
                root.get("errorMessage").alias("errorMessage")
        );

        List<Predicate> predicates = buildPredicates(cb, root, search, status, requestType, providerId, startTime, endTime);
        if (!predicates.isEmpty()) dataQuery.where(predicates.toArray(new Predicate[0]));
        dataQuery.orderBy(cb.desc(root.get("timestamp")));

        TypedQuery<Tuple> typedQuery = entityManager.createQuery(dataQuery);
        typedQuery.setFirstResult(page * size);
        typedQuery.setMaxResults(size);

        List<RequestLogEntity> content = typedQuery.getResultList().stream()
                .map(RequestLogService::tupleToLog)
                .toList();

        fillAccountNames(content);

        return new PageImpl<>(content, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "timestamp")), total);
    }

    private static RequestLogEntity tupleToLog(Tuple t) {
        RequestLogEntity log = new RequestLogEntity();
        log.setId(t.get("id", String.class));
        log.setTimestamp(t.get("timestamp", Instant.class));
        log.setStatus(t.get("status", String.class));
        log.setStatusCode(t.get("statusCode", Integer.class) != null ? t.get("statusCode", Integer.class) : 0);
        log.setMethod(t.get("method", String.class));
        log.setUrl(t.get("url", String.class));
        log.setModel(t.get("model", String.class));
        log.setActualModel(t.get("actualModel", String.class));
        log.setProviderId(t.get("providerId", String.class));
        log.setAccountId(t.get("accountId", String.class));
        log.setLatency(t.get("latency", Long.class) != null ? t.get("latency", Long.class) : 0L);
        log.setStreamRequest(Boolean.TRUE.equals(t.get("streamRequest", Boolean.class)));
        log.setRequestType(t.get("requestType", String.class));
        log.setErrorMessage(t.get("errorMessage", String.class));
        return log;
    }

    private static List<Predicate> buildPredicates(CriteriaBuilder cb, Root<RequestLogEntity> root, String search, String status, String requestType, String providerId, Instant startTime, Instant endTime) {
        List<Predicate> predicates = new ArrayList<>();

        if (search != null && !search.isEmpty()) {
            String pattern = "%" + search + "%";
            List<Predicate> searchPreds = new ArrayList<>();
            searchPreds.add(cb.like(root.get("model"), pattern));
            searchPreds.add(cb.like(root.get("actualModel"), pattern));
            searchPreds.add(cb.like(root.get("providerId"), pattern));
            searchPreds.add(cb.like(root.get("accountId"), pattern));
            searchPreds.add(cb.like(root.get("status"), pattern));
            searchPreds.add(cb.like(root.get("requestType"), pattern));
            predicates.add(cb.or(searchPreds.toArray(new Predicate[0])));
        }
        if (status != null) {
            predicates.add(cb.equal(root.get("status"), status));
        }
        if (requestType != null) {
            predicates.add(cb.equal(root.get("requestType"), requestType));
        }
        if (providerId != null) {
            predicates.add(cb.equal(root.get("providerId"), providerId));
        }
        if (startTime != null) {
            predicates.add(cb.greaterThanOrEqualTo(root.get("timestamp"), startTime));
        }
        if (endTime != null) {
            predicates.add(cb.lessThanOrEqualTo(root.get("timestamp"), endTime));
        }
        return predicates;
    }

    private void fillAccountNames(List<RequestLogEntity> logs) {
        Set<String> accountIds = logs.stream()
                .map(RequestLogEntity::getAccountId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (accountIds.isEmpty()) return;
        Map<String, String> nameMap = accountRepository.findAllById(accountIds).stream()
                .collect(Collectors.toMap(a -> a.getId(), a -> {
                    String name = a.getName();
                    if (name != null && !name.isBlank()) return name;
                    String email = a.getEmail();
                    return email != null ? email : a.getId();
                }));
        logs.forEach(log -> {
            if (log.getAccountId() != null) {
                log.setAccountName(nameMap.getOrDefault(log.getAccountId(), log.getAccountId()));
            }
        });
    }

    public List<RequestLogEntity> list() {
        return requestLogRepository.findAll();
    }

    @Transactional(readOnly = true)
    public RequestLogEntity getById(String id) {
        RequestLogEntity log = requestLogRepository.findById(id).orElse(null);
        if (log != null) {
            fillAccountNames(List.of(log));
        }
        return log;
    }

    public RequestLogEntity save(RequestLogEntity log) {
        if (log.getId() == null) {
            log.setId(idService.id("req"));
        }
        log.setRequestBody(redactionService.redactText(log.getRequestBody()));
        log.setResponseBody(redactionService.redactText(log.getResponseBody()));
        log.setErrorMessage(redactionService.redactText(log.getErrorMessage()));
        return requestLogRepository.save(log);
    }

    @Transactional
    public int deleteByTimeRange(Instant before) {
        return requestLogRepository.deleteByTimestampBefore(before);
    }

    @Transactional
    public int deleteByTimeRange(Instant start, Instant end) {
        return requestLogRepository.deleteByTimestampBetween(start, end);
    }

    @Transactional
    public int deleteByIds(List<String> ids) {
        return requestLogRepository.deleteAllByIdIn(ids);
    }

    @Transactional
    public void deleteAll() {
        requestLogRepository.deleteAll();
    }

    public Map<String, Object> statistics() {
        long total = requestLogRepository.count();
        long success = 0;
        List<Object[]> grouped = requestLogRepository.countGroupedByStatus();
        for (Object[] row : grouped) {
            if ("success".equalsIgnoreCase((String) row[0])) {
                success = ((Number) row[1]).longValue();
                break;
            }
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalRequests", total);
        stats.put("successRequests", success);
        stats.put("failedRequests", total - success);
        Double avg = requestLogRepository.averageLatency();
        stats.put("averageLatency", avg != null ? avg : 0);
        return stats;
    }

    public List<Map<String, Object>> dailyStatistics() {
        List<Map<String, Object>> result = new ArrayList<>();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        for (int i = 6; i >= 0; i--) {
            LocalDate date = today.minusDays(i);
            ZonedDateTime dayStart = date.atStartOfDay(zone);
            Instant start = dayStart.toInstant();
            Instant end = dayStart.plusDays(1).toInstant();
            long total = requestLogRepository.countByTimestampBetween(start, end);
            long success = requestLogRepository.countSuccessByTimestampBetween(start, end);
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("date", date.toString());
            day.put("total", total);
            day.put("success", success);
            day.put("failed", total - success);
            result.add(day);
        }
        return result;
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception error) {
            return String.valueOf(value);
        }
    }
}
