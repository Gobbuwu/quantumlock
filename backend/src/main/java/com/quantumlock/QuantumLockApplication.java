package com.quantumlock;

import com.quantumlock.account.AccountRepository;
import com.quantumlock.auth.ApiKeyService;
import com.quantumlock.auth.IssueApiKeyCommand;
import com.quantumlock.auth.RevokeApiKeysCommand;
import com.quantumlock.tls.NewTlsCertificateCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point of the QuantumLock REST API.
 *
 * <p>Started with the argument {@code issue-api-key} or {@code revoke-api-keys} it does not start the web server: it
 * issues one API key, or revokes all of a team's keys, and exits (see {@link IssueApiKeyCommand} and
 * {@link RevokeApiKeysCommand}). With {@code new-tls-certificate} it prints a private key and certificate for TLS
 * on this computer and exits ({@link NewTlsCertificateCommand}).
 */
@SpringBootApplication
@EnableScheduling // for AuditRetention (KAN-57), which does nothing unless AUDIT_RETENTION_DAYS is set
public class QuantumLockApplication {

    /** A command run instead of the web server. */
    private interface Command {
        int run(String[] args, ApiKeyService apiKeys, AccountRepository accounts);
    }

    public static void main(String[] args) {
        if (IssueApiKeyCommand.isMistyped(args)) {
            System.err.println(IssueApiKeyCommand.USAGE);
            System.exit(2);
        }
        if (RevokeApiKeysCommand.isMistyped(args)) {
            System.err.println(RevokeApiKeysCommand.USAGE);
            System.exit(2);
        }
        if (NewTlsCertificateCommand.isMistyped(args)) {
            System.err.println(NewTlsCertificateCommand.USAGE);
            System.exit(2);
        }
        if (NewTlsCertificateCommand.isRequested(args)) {
            // Needs no settings and no database, so the application is not started for it.
            System.exit(NewTlsCertificateCommand.run(args, System.out, System.err));
        }
        if (IssueApiKeyCommand.isRequested(args)) {
            System.exit(runCommand(args, (a, keys, accounts) ->
                    IssueApiKeyCommand.run(a, keys, accounts, System.out, System.err)));
        }
        if (RevokeApiKeysCommand.isRequested(args)) {
            System.exit(runCommand(args, (a, keys, accounts) ->
                    RevokeApiKeysCommand.run(a, keys, accounts, System.out, System.err)));
        }
        SpringApplication.run(QuantumLockApplication.class, args);
    }

    /** Starts the application without the web server, runs the command and returns its exit code. */
    private static int runCommand(String[] args, Command command) {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(QuantumLockApplication.class)
                .web(WebApplicationType.NONE)
                .run(IssueApiKeyCommand.springOptions(args))) {
            return command.run(args, context.getBean(ApiKeyService.class), context.getBean(AccountRepository.class));
        }
    }
}
