package com.quantumlock.keys;

import java.util.UUID;
import java.util.regex.Pattern;

import com.quantumlock.api.ApiException;
import org.springframework.http.HttpStatus;

/**
 * The checked paging values of a key pair list request (KAN-45). Every value comes from the query string as text
 * and is checked strictly here, so anything unexpected gets the same 400 invalid_request and nothing is echoed back.
 *
 * @param limit  most key pairs in the page, 1 to {@value #MAX_LIMIT}
 * @param before id of the last key pair of the previous page, or null for the newest key pairs
 */
public record KeyPairQuery(int limit, UUID before) {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 100;

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern LIMIT_TEXT = Pattern.compile("[1-9][0-9]{0,2}");

    /** Checks the raw query values. Null means the parameter was not given. */
    public static KeyPairQuery parse(String limit, String before) {
        return new KeyPairQuery(limit == null ? DEFAULT_LIMIT : limit(limit), before == null ? null : uuid(before));
    }

    private static int limit(String text) {
        if (!LIMIT_TEXT.matcher(text).matches()) {
            throw invalid();
        }
        int value = Integer.parseInt(text);
        if (value > MAX_LIMIT) {
            throw invalid();
        }
        return value;
    }

    private static UUID uuid(String text) {
        // One spelling only (lower case, with dashes), so the same cursor cannot be written two ways.
        if (!UUID_TEXT.matcher(text).matches()) {
            throw invalid();
        }
        return UUID.fromString(text);
    }

    static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_request");
    }
}
