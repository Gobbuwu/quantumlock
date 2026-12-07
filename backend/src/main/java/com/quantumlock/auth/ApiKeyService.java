package com.quantumlock.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.quantumlock.account.AccountRepository;
import com.quantumlock.api.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issues, checks and revokes API keys (task 3.3). */
@Service
public class ApiKeyService {

    private final ApiKeyRepository apiKeys;
    private final AccountRepository accounts;
    private final ApiKeySettings settings;
    private final Clock clock = Clock.systemUTC();

    public ApiKeyService(ApiKeyRepository apiKeys, AccountRepository accounts, ApiKeySettings settings) {
        this.apiKeys = apiKeys;
        this.accounts = accounts;
        this.settings = settings;
    }

    /**
     * Creates a key for the account through the API, only while the team has fewer than API_KEYS_MAX_ACTIVE keys
     * that are not revoked (KAN-46), otherwise 409 api_key_limit_reached, and only while fewer than
     * API_KEYS_MAX_CREATED_PER_DAY keys were created for it in the last 24 hours, revoked or not and however they
     * were made (KAN-57), otherwise 409 api_key_daily_limit_reached. Nothing is created then. The team's account
     * row stays locked from the counts to the insert, so two requests at the same moment cannot both pass a check.
     */
    @Transactional
    public IssuedApiKey issueWithinLimit(UUID accountId, String environment) {
        // The caller's key belongs to this account, so it exists; the lookup is for the lock.
        accounts.findForUpdate(accountId).orElseThrow(IllegalStateException::new);
        if (apiKeys.countByAccountIdAndRevokedFalse(accountId) >= settings.maxActive()) {
            throw new ApiException(HttpStatus.CONFLICT, "api_key_limit_reached");
        }
        Instant aDayAgo = clock.instant().minus(Duration.ofDays(1));
        if (apiKeys.countByAccountIdAndCreatedAtAfter(accountId, aDayAgo) >= settings.maxCreatedPerDay()) {
            throw new ApiException(HttpStatus.CONFLICT, "api_key_daily_limit_reached");
        }
        return issue(accountId, environment);
    }

    /**
     * Creates a key for the account without checking the caps. Only for the issue-api-key command, which is the
     * way back in when every key is lost, and for tests. Only its hash is stored; the key is returned once, here.
     */
    @Transactional
    public IssuedApiKey issue(UUID accountId, String environment) {
        String key = ApiKeys.newKey(environment);
        ApiKeyEntity entity = new ApiKeyEntity(UUID.randomUUID(), accountId, ApiKeys.hash(key), environment,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
        return new IssuedApiKey(apiKeys.save(entity), key);
    }

    /**
     * Finds who a presented key belongs to. Empty for every kind of failure (missing, malformed, unknown,
     * revoked), so the caller can give the same answer for all of them.
     */
    @Transactional(readOnly = true)
    public Optional<Caller> authenticate(String presentedKey) {
        if (!ApiKeys.hasValidFormat(presentedKey)) {
            return Optional.empty();
        }
        String hash = ApiKeys.hash(presentedKey);
        return apiKeys.findByKeyHash(hash)
                .filter(stored -> ApiKeys.sameHash(hash, stored.getKeyHash()))
                .filter(stored -> !stored.isRevoked())
                .map(stored -> new Caller(stored.getAccountId(), stored.getApiKeyId()));
    }

    /** Keys of the account that are not revoked. */
    @Transactional(readOnly = true)
    public long activeCount(UUID accountId) {
        return apiKeys.countByAccountIdAndRevokedFalse(accountId);
    }

    /** The cap that {@link #issueWithinLimit} enforces. */
    public int maxActive() {
        return settings.maxActive();
    }

    @Transactional(readOnly = true)
    public List<ApiKeyEntity> list(UUID accountId) {
        return apiKeys.findByAccountIdOrderByCreatedAtDesc(accountId);
    }

    /** Revokes every key of the account that is not revoked yet, and returns how many (KAN-54). */
    @Transactional
    public int revokeAll(UUID accountId) {
        int revoked = 0;
        for (ApiKeyEntity key : apiKeys.findByAccountIdOrderByCreatedAtDesc(accountId)) {
            if (!key.isRevoked()) {
                key.revoke();
                apiKeys.save(key);
                revoked++;
            }
        }
        return revoked;
    }

    /**
     * Revokes one of the account's keys. It stops working on the next request. Revoking twice is allowed.
     * A key of another account is reported exactly like a key that does not exist.
     */
    @Transactional
    public void revoke(UUID accountId, UUID apiKeyId) {
        ApiKeyEntity key = apiKeys.findByApiKeyIdAndAccountId(apiKeyId, accountId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "api_key_not_found"));
        key.revoke();
        apiKeys.save(key);
    }
}
