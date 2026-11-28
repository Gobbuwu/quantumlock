package com.quantumlock.keys;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A page of the team's key pairs, newest first (KAN-45).
 *
 * @param keyPairs   at most the requested limit of key pairs
 * @param nextBefore pass as "before" to get the next, older page; null when there are no older key pairs
 */
public record KeyPairPage(
        List<KeyPairResponse> keyPairs,
        @Schema(nullable = true) String nextBefore) {
}
