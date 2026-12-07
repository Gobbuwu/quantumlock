package com.quantumlock.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {

    List<AuditLogEntity> findByAccountIdOrderByCreatedAtDesc(UUID accountId);

    List<AuditLogEntity> findByKeyPairId(UUID keyPairId);

    /** Deletes the entries of all teams made before the moment and returns how many (KAN-57, AuditRetention). */
    @Modifying
    @Transactional
    @Query("DELETE FROM AuditLogEntity a WHERE a.createdAt < :moment")
    int deleteOlderThan(@Param("moment") Instant moment);
}
