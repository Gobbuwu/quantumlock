package com.quantumlock.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The most API keys a team may have that are not revoked (KAN-46). Set in backend/.env as API_KEYS_MAX_ACTIVE
 * (default 10, 1 to 1000). The application refuses to start with a value outside that range.
 */
@Component
public class ApiKeySettings {

    static final int LARGEST_MAX_ACTIVE = 1000;

    private final int maxActive;

    public ApiKeySettings(@Value("${quantumlock.api-keys.max-active-per-team:10}") int maxActive) {
        if (maxActive < 1 || maxActive > LARGEST_MAX_ACTIVE) {
            throw new IllegalStateException("API_KEYS_MAX_ACTIVE must be 1 to " + LARGEST_MAX_ACTIVE + ".");
        }
        this.maxActive = maxActive;
    }

    public int maxActive() {
        return maxActive;
    }
}
