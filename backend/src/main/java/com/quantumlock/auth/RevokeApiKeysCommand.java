package com.quantumlock.auth;

import java.io.PrintStream;
import java.util.Locale;
import java.util.UUID;

import com.quantumlock.account.AccountRepository;

/**
 * One-off command that revokes every API key of a team, the way back when a key was stolen (KAN-54).
 *
 * <pre>
 *   mvnw spring-boot:run "-Dspring-boot.run.arguments=revoke-api-keys"
 *   mvnw spring-boot:run "-Dspring-boot.run.arguments=revoke-api-keys &lt;account id&gt;"
 * </pre>
 *
 * <p>All keys of a team share one rate limit, so a stolen key can use up the team's requests every minute, and the
 * API call that would revoke it is then refused too. This command does not go through the API: it needs the same
 * access to the computer and the database as {@code issue-api-key}, which then gives the team a new key.
 * Without an account id it uses the demo team from database/seed.sql.
 */
public final class RevokeApiKeysCommand {

    public static final String NAME = "revoke-api-keys";

    /** Printed for a wrong command line. */
    public static final String USAGE = "Usage: " + NAME + " [account id], separated by a space, for example "
            + "\"-Dspring-boot.run.arguments=" + NAME + " <account id>\"";

    private RevokeApiKeysCommand() {
    }

    /** True when the program was started to run this command instead of the web server. */
    public static boolean isRequested(String[] args) {
        String[] plain = IssueApiKeyCommand.plainArguments(args);
        return plain.length > 0 && NAME.equals(plain[0]);
    }

    /** True when the first argument looks like this command but is not exactly it, such as {@code revoke-api-keys,<id>}. */
    public static boolean isMistyped(String[] args) {
        String[] plain = IssueApiKeyCommand.plainArguments(args);
        return plain.length > 0 && !NAME.equals(plain[0])
                && plain[0].toLowerCase(Locale.ROOT).startsWith("revoke-api-key");
    }

    /** Runs the command and returns the process exit code: 0 on success, 2 for a bad account id. */
    public static int run(String[] allArgs, ApiKeyService apiKeys, AccountRepository accounts, PrintStream out,
            PrintStream err) {
        String[] args = IssueApiKeyCommand.plainArguments(allArgs);
        if (args.length > 2) {
            err.println(USAGE);
            return 2;
        }
        UUID accountId;
        try {
            accountId = args.length == 2 ? UUID.fromString(args[1]) : IssueApiKeyCommand.DEMO_ACCOUNT;
        } catch (IllegalArgumentException e) {
            err.println("Not an account id. " + USAGE);
            return 2;
        }
        if (!accounts.existsById(accountId)) {
            err.println("No such account. Has database/seed.sql been run?");
            return 2;
        }
        int revoked = apiKeys.revokeAll(accountId);
        out.println();
        out.println("Revoked " + revoked + " API key" + (revoked == 1 ? "" : "s") + " of account " + accountId
                + ". Revoked keys stop working on the next request.");
        out.println("Issue a new one with issue-api-key.");
        out.println();
        return 0;
    }
}
