package com.quantumlock.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The caps on a team's API keys, set in backend/.env. API_KEYS_MAX_ACTIVE (default 10, 1 to 1000): the most keys
 * that are not revoked (KAN-46). API_KEYS_MAX_CREATED_PER_DAY (default 20, 1 to 1000): the most keys created in
 * any 24 hours, revoked or not, so creating and revoking in turn cannot fill the api_keys table (KAN-57). The
 * application refuses to start with a value outside its range.
 */
@Component
public class ApiKeySettings {

    static final int LARGEST_MAX_ACTIVE = 1000;

    static final int LARGEST_MAX_CREATED_PER_DAY = 1000;

    private final int maxActive;
    private final int maxCreatedPerDay;

    public ApiKeySettings(@Value("${quantumlock.api-keys.max-active-per-team:10}") int maxActive,
            @Value("${quantumlock.api-keys.max-created-per-day:20}") int maxCreatedPerDay) {
        if (maxActive < 1 || maxActive > LARGEST_MAX_ACTIVE) {
            throw new IllegalStateException("API_KEYS_MAX_ACTIVE must be 1 to " + LARGEST_MAX_ACTIVE + ".");
        }
        if (maxCreatedPerDay < 1 || maxCreatedPerDay > LARGEST_MAX_CREATED_PER_DAY) {
            throw new IllegalStateException(
                    "API_KEYS_MAX_CREATED_PER_DAY must be 1 to " + LARGEST_MAX_CREATED_PER_DAY + ".");
        }
        this.maxActive = maxActive;
        this.maxCreatedPerDay = maxCreatedPerDay;
    }

    public int maxCreatedPerDay() {
        return maxCreatedPerDay;
    }

    public int maxActive() {
        return maxActive;
    }
}
