package com.quantumlock.tls;

import java.io.IOException;
import java.io.PrintStream;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Locale;

/**
 * The {@code new-tls-certificate} command (KAN-59): prints a new private key and its certificate for running the
 * API over TLS on this computer, as PEM text, and exits. The web server does not start and no setting or database
 * is needed.
 *
 * <p>It prints the two and does not write files, because the output contains a secret: the caller (demo/setup, or
 * a person) puts the "PRIVATE KEY" block into a file only they can read and the "CERTIFICATE" block into a file to
 * give to clients, then points TLS_PRIVATE_KEY and TLS_CERTIFICATE at them (see the README).
 */
public final class NewTlsCertificateCommand {

    /** The command's name: the first program argument. */
    public static final String NAME = "new-tls-certificate";

    public static final String USAGE = "Usage: " + NAME + " (no further arguments). Prints a private key and its "
            + "certificate as PEM text. Keep the private key block secret.";

    private NewTlsCertificateCommand() {
    }

    public static boolean isRequested(String[] args) {
        return args.length > 0 && NAME.equals(args[0]);
    }

    /**
     * True when the first argument looks like this command but is not exactly it, for example
     * {@code New-TLS-Certificate}. The program then stops with {@link #USAGE} instead of quietly starting the web
     * server.
     */
    public static boolean isMistyped(String[] args) {
        return args.length > 0 && !NAME.equals(args[0]) && args[0].toLowerCase(Locale.ROOT).startsWith(NAME);
    }

    /** Prints the key and the certificate to {@code out}. Returns the exit code: 0, or 2 for wrong arguments. */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 1) {
            err.println(USAGE);
            return 2;
        }
        try {
            LocalCertificate created = LocalCertificate.create(Instant.now());
            out.print(created.privateKeyPem());
            out.print(created.certificatePem());
            out.flush();
            return 0;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            // By type only: nothing of the key may end up in an error message.
            err.println("Creating the certificate failed (" + e.getClass().getSimpleName() + ").");
            return 1;
        }
    }
}
