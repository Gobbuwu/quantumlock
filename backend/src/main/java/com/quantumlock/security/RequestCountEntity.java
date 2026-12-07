package com.quantumlock.security;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * A row of the request_counts table (database/schema.sql): how many requests a team made in one slot of time
 * (KAN-58). A slot is the Unix time divided by {@code slotSeconds}: one second for the limit per minute, one hour for
 * the limit per day. The key is chosen by the application, so saving a new row is always an INSERT.
 */
@Entity
@Table(name = "request_counts")
@IdClass(RequestCountId.class)
public class RequestCountEntity implements Persistable<RequestCountId> {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    @Id
    @Column(name = "slot_seconds")
    private int slotSeconds;

    @Id
    @Column(name = "slot")
    private long slot;

    @Column(name = "requests", nullable = false)
    private int requests;

    @Transient
    private boolean isNew = true;

    protected RequestCountEntity() {
        // for JPA
    }

    /** The first request of the team in this slot. */
    RequestCountEntity(UUID accountId, int slotSeconds, long slot) {
        this.accountId = accountId;
        this.slotSeconds = slotSeconds;
        this.slot = slot;
        this.requests = 1;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public RequestCountId getId() {
        return new RequestCountId(accountId, slotSeconds, slot);
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    int getSlotSeconds() {
        return slotSeconds;
    }

    long getSlot() {
        return slot;
    }

    int getRequests() {
        return requests;
    }

    void addOne() {
        requests++;
    }
}
