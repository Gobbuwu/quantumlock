package com.quantumlock.keys;

/** The team already stores KEY_PAIRS_MAX_PER_TEAM key pairs, so one more was not saved (KAN-57). */
class KeyPairLimitReachedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    KeyPairLimitReachedException() {
        super("key pair limit reached");
    }
}
