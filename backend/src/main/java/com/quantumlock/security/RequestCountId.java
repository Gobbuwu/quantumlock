package com.quantumlock.security;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** The key of a {@link RequestCountEntity}: a team, the length of the slot in seconds and the slot's number. */
public class RequestCountId implements Serializable {

    private static final long serialVersionUID = 1L;

    private UUID accountId;
    private int slotSeconds;
    private long slot;

    protected RequestCountId() {
        // for JPA
    }

    public RequestCountId(UUID accountId, int slotSeconds, long slot) {
        this.accountId = accountId;
        this.slotSeconds = slotSeconds;
        this.slot = slot;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RequestCountId id
                && slotSeconds == id.slotSeconds
                && slot == id.slot
                && Objects.equals(accountId, id.accountId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(accountId, slotSeconds, slot);
    }
}
