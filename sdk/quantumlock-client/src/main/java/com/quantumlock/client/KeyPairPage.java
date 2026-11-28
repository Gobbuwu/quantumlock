package com.quantumlock.client;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A page of the team's key pairs, newest first. */
public final class KeyPairPage {

    private final List<KeyPairInfo> keyPairs;
    private final UUID nextBefore;

    KeyPairPage(List<KeyPairInfo> keyPairs, UUID nextBefore) {
        this.keyPairs = List.copyOf(keyPairs);
        this.nextBefore = nextBefore;
    }

    /** The key pairs of this page, newest first. Unmodifiable. */
    public List<KeyPairInfo> keyPairs() {
        return keyPairs;
    }

    /** Pass to {@link KeyPairQuery#before(UUID)} for the next, older page. Empty on the last page. */
    public Optional<UUID> nextBefore() {
        return Optional.ofNullable(nextBefore);
    }

    @Override
    public String toString() {
        return "KeyPairPage[" + keyPairs.size() + " key pairs, nextBefore=" + nextBefore + "]";
    }
}
