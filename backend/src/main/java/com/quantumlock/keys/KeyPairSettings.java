package com.quantumlock.keys;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The most key pairs a team may have stored, whatever their state (KAN-57). Set in backend/.env as
 * KEY_PAIRS_MAX_PER_TEAM (default 1000, 1 to 1000000). Rotated and revoked key pairs count too: their rows stay
 * for the audit trail, so they use storage like any other. The application refuses to start with a value outside
 * the range.
 */
@Component
public class KeyPairSettings {

    static final int LARGEST_MAX_PER_TEAM = 1_000_000;

    private final int maxPerTeam;

    public KeyPairSettings(@Value("${quantumlock.key-pairs.max-per-team:1000}") int maxPerTeam) {
        if (maxPerTeam < 1 || maxPerTeam > LARGEST_MAX_PER_TEAM) {
            throw new IllegalStateException("KEY_PAIRS_MAX_PER_TEAM must be 1 to " + LARGEST_MAX_PER_TEAM + ".");
        }
        this.maxPerTeam = maxPerTeam;
    }

    public int maxPerTeam() {
        return maxPerTeam;
    }
}
