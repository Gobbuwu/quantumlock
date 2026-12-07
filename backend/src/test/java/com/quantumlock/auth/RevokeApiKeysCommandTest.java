package com.quantumlock.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.quantumlock.account.AccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** The command that revokes all of a team's API keys, the way back from a stolen key (KAN-54). */
@SpringBootTest
@ActiveProfiles("test")
class RevokeApiKeysCommandTest {

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @Test
    void recognisesOnlyItsOwnName() {
        assertThat(RevokeApiKeysCommand.isRequested(new String[] {"revoke-api-keys"})).isTrue();
        assertThat(RevokeApiKeysCommand.isRequested(new String[] {"--server.port=9090", "revoke-api-keys"})).isTrue();
        assertThat(RevokeApiKeysCommand.isRequested(new String[] {"issue-api-key"})).isFalse();
        assertThat(RevokeApiKeysCommand.isRequested(new String[] {})).isFalse();
        assertThat(RevokeApiKeysCommand.isMistyped(new String[] {"revoke-api-keys," + UUID.randomUUID()})).isTrue();
        assertThat(RevokeApiKeysCommand.isMistyped(new String[] {"revoke-api-key"})).isTrue();
        assertThat(RevokeApiKeysCommand.isMistyped(new String[] {"revoke-api-keys"})).isFalse();
        assertThat(IssueApiKeyCommand.isMistyped(new String[] {"revoke-api-keys"})).isFalse();
    }

    @Test
    void revokesEveryKeyOfTheTeamAndNoOtherTeams() {
        UUID team = newTeam();
        UUID other = newTeam();
        String first = apiKeys.issue(team, "test").key();
        String second = apiKeys.issue(team, "test").key();
        String otherKey = apiKeys.issue(other, "test").key();

        int code = RevokeApiKeysCommand.run(new String[] {"revoke-api-keys", team.toString()}, apiKeys, accounts,
                print(out), print(err));

        assertThat(code).isZero();
        assertThat(text(out)).contains("Revoked 2 API keys of account " + team);
        assertThat(apiKeys.authenticate(first)).isEmpty();
        assertThat(apiKeys.authenticate(second)).isEmpty();
        assertThat(apiKeys.authenticate(otherKey)).isPresent();
        assertThat(apiKeys.activeCount(team)).isZero();
    }

    @Test
    void refusesAnUnknownOrMalformedAccount() {
        assertThat(RevokeApiKeysCommand.run(new String[] {"revoke-api-keys", "nope"}, apiKeys, accounts, print(out),
                print(err))).isEqualTo(2);
        assertThat(RevokeApiKeysCommand.run(new String[] {"revoke-api-keys", UUID.randomUUID().toString()}, apiKeys,
                accounts, print(out), print(err))).isEqualTo(2);
        assertThat(text(err)).contains("Not an account id.").contains("No such account.");
    }

    private UUID newTeam() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                id, "Revoke test team", "revoke-test@example.com");
        return id;
    }

    private static PrintStream print(ByteArrayOutputStream bytes) {
        return new PrintStream(bytes, true, StandardCharsets.UTF_8);
    }

    private static String text(ByteArrayOutputStream bytes) {
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
