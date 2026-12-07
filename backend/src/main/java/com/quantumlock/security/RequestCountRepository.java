package com.quantumlock.security;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RequestCountRepository extends JpaRepository<RequestCountEntity, RequestCountId> {

    /** Every count of the team. Old ones are deleted on each request, so there are never many. */
    List<RequestCountEntity> findByAccountId(UUID accountId);

    /** Forgets the team's counts for slots that no longer count. */
    @Modifying
    @Query("DELETE FROM RequestCountEntity r WHERE r.accountId = :accountId AND r.slotSeconds = :slotSeconds "
            + "AND r.slot < :oldestSlot")
    int deleteOlder(@Param("accountId") UUID accountId, @Param("slotSeconds") int slotSeconds,
            @Param("oldestSlot") long oldestSlot);
}
