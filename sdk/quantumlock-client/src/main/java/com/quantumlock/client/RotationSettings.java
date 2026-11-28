package com.quantumlock.client;

/**
 * The server's grace period settings for key rotation (KAN-49), in whole days: {@code defaultGracePeriodDays} is
 * what {@link QuantumLockClient#rotate(java.util.UUID)} gets, {@code maxGracePeriodDays} the longest that
 * {@link QuantumLockClient#rotate(java.util.UUID, Integer)} accepts.
 */
public record RotationSettings(int defaultGracePeriodDays, int maxGracePeriodDays) {

    /** The largest maximum a server can be set to (about ten years). */
    public static final int LARGEST_MAX_DAYS = 3650;
}
