package com.quantumlock.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Logs in to the database only with SCRAM-SHA-256, so an impostor on the database port gets neither the password nor
 * the backend's queries (KAN-53).
 *
 * <p>PostgreSQL listens on a port of this computer, and any program can take that port while PostgreSQL is stopped.
 * Without a rule the driver sends the password in cleartext when asked, and accepts a server that asks for no login
 * at all, then sends it every query. SCRAM-SHA-256 is the PostgreSQL default since version 14, never sends the password
 * and makes the server prove that it knows it, so the driver refuses everything else before sending anything.
 *
 * <p>{@code DB_REQUIRE_AUTH} changes the rule, with the values of PostgreSQL's require_auth. Only a server that lets
 * local programs in without a password needs it (for example {@code none} for Homebrew's default), and such a server
 * already lets every account on the computer read the database. Set only for PostgreSQL: other drivers, such as the
 * tests' H2, refuse unknown settings.
 */
@Configuration
public class DatabaseAuthConfig {

    /** The pgjdbc connection property, with the same meaning as libpq's require_auth. */
    public static final String REQUIRE_AUTH = "requireAuth";

    /** The setting that holds the rule (DB_REQUIRE_AUTH). */
    static final String SETTING = "quantumlock.database.require-auth";

    /** The default rule: SCRAM-SHA-256 only. */
    public static final String DEFAULT_AUTH = "scram-sha-256";

    @Bean
    public static BeanPostProcessor databaseAuthPostProcessor(Environment environment) {
        String allowed = allowedAuth(environment.getProperty(SETTING, DEFAULT_AUTH));
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof HikariDataSource dataSource) {
                    restrict(dataSource, allowed);
                }
                return bean;
            }
        };
    }

    /** The rule to use. An empty one would let the driver accept any method, so it stops the start instead. */
    static String allowedAuth(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("DB_REQUIRE_AUTH must not be empty. Leave it out for " + DEFAULT_AUTH + ".");
        }
        return value.trim();
    }

    /** Adds the rule to a PostgreSQL data source that has not started its pool yet. */
    static void restrict(HikariDataSource dataSource, String allowed) {
        String url = dataSource.getJdbcUrl();
        if (url != null && url.startsWith("jdbc:postgresql:")) {
            dataSource.addDataSourceProperty(REQUIRE_AUTH, allowed);
        }
    }
}
