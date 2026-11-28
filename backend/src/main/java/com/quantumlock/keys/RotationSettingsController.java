package com.quantumlock.keys;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The grace period settings of this server (KAN-49), so a client can offer the default that a rotation without
 * {@code gracePeriodDays} gets and refuse a longer period than the server allows before sending it. Needs an API key
 * like every other endpoint. The values are server settings, the same for every team, never a secret.
 */
@RestController
@Tag(name = "Keys", description = "Generate, list, rotate and revoke post-quantum key pairs")
public class RotationSettingsController {

    private final RotationSettings rotation;

    RotationSettingsController(RotationSettings rotation) {
        this.rotation = rotation;
    }

    /** {@code defaultGracePeriodDays}: what a rotation without a grace period gets; {@code maxGracePeriodDays}: the most allowed. */
    public record RotationSettingsResponse(int defaultGracePeriodDays, int maxGracePeriodDays) {
    }

    @GetMapping("/api/v1/rotation-settings")
    @Operation(summary = "The server's grace period settings for key rotation: the default (used when "
            + "gracePeriodDays is left out) and the maximum, in whole days.")
    public RotationSettingsResponse get() {
        return new RotationSettingsResponse(rotation.defaultDays(), rotation.maxDays());
    }
}
