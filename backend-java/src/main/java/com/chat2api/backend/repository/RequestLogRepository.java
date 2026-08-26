package com.chat2api.backend.repository;

import com.chat2api.backend.domain.RequestLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface RequestLogRepository extends JpaRepository<RequestLogEntity, String>, JpaSpecificationExecutor<RequestLogEntity> {

    @Modifying
    @Query("DELETE FROM RequestLogEntity r WHERE r.timestamp < :before")
    int deleteByTimestampBefore(@Param("before") Instant before);

    @Modifying
    @Query("DELETE FROM RequestLogEntity r WHERE r.timestamp >= :start AND r.timestamp <= :end")
    int deleteByTimestampBetween(@Param("start") Instant start, @Param("end") Instant end);

    @Modifying
    @Query("DELETE FROM RequestLogEntity r WHERE r.id IN :ids")
    int deleteAllByIdIn(@Param("ids") List<String> ids);

    @Query("SELECT r.status, COUNT(r) FROM RequestLogEntity r GROUP BY r.status")
    List<Object[]> countGroupedByStatus();

    @Query("SELECT COUNT(r) FROM RequestLogEntity r WHERE r.timestamp >= :start AND r.timestamp < :end")
    long countByTimestampBetween(@Param("start") Instant start, @Param("end") Instant end);

    @Query("SELECT COUNT(r) FROM RequestLogEntity r WHERE r.timestamp >= :start AND r.timestamp < :end AND r.status = 'success'")
    long countSuccessByTimestampBetween(@Param("start") Instant start, @Param("end") Instant end);

    @Query("SELECT AVG(r.latency) FROM RequestLogEntity r")
    Double averageLatency();
}
