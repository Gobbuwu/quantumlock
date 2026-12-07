package com.quantumlock.keys;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Database access for key pairs. Every lookup the API uses includes the account id, so one team
 * can never read another team's keys by guessing an id.
 */
public interface KeyPairRepository extends JpaRepository<KeyPairEntity, UUID> {

    List<KeyPairEntity> findByAccountIdOrderByCreatedAtDesc(UUID accountId);

    /** Every key pair the account has stored, whatever its state: what the cap counts (KAN-57). */
    long countByAccountId(UUID accountId);

    /**
     * The newest key pairs of the account, ties on the time broken by the larger id: the first page of the list.
     * The page size comes from {@code page}.
     */
    @Query("SELECT k FROM KeyPairEntity k WHERE k.accountId = :accountId ORDER BY k.createdAt DESC, k.keyPairId DESC")
    List<KeyPairEntity> findNewest(@Param("accountId") UUID accountId, Pageable page);

    /**
     * The key pairs that come after the cursor row (time {@code time}, id {@code id}) in the same order: a later
     * page. Keyset paging, so key pairs made while someone pages never repeat or push a row off a page.
     */
    @Query("SELECT k FROM KeyPairEntity k WHERE k.accountId = :accountId AND k.createdAt <= :time "
            + "AND (k.createdAt < :time OR k.keyPairId < :id) ORDER BY k.createdAt DESC, k.keyPairId DESC")
    List<KeyPairEntity> findOlder(@Param("accountId") UUID accountId, @Param("time") Instant time,
            @Param("id") UUID id, Pageable page);

    Optional<KeyPairEntity> findByKeyPairIdAndAccountId(UUID keyPairId, UUID accountId);

    /**
     * The same lookup with the row locked (SELECT ... FOR UPDATE) until the transaction ends, so two status
     * changes of one key pair (two rotations, or a rotation and a revocation) run one after the other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM KeyPairEntity k WHERE k.keyPairId = :keyPairId AND k.accountId = :accountId")
    Optional<KeyPairEntity> findForUpdate(@Param("keyPairId") UUID keyPairId, @Param("accountId") UUID accountId);
}
