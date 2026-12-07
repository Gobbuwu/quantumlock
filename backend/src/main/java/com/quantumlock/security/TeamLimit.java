package com.quantumlock.security;

import java.util.UUID;

/** Decides whether a team may make one more request now. */
@FunctionalInterface
public interface TeamLimit {

    /**
     * Counts one request for the team unless it is at a limit. Returns 0 when the request may go ahead, otherwise
     * the whole seconds to wait (at least 1), for a Retry-After header.
     */
    long acquire(UUID accountId);
}
