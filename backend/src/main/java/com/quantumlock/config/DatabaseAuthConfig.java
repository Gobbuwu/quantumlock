package com.quantumlock.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Never sends the database password in a form another program could read or crack (KAN-53).
 *
 * <p>PostgreSQL listens on a port of this computer, and any program can take that port while PostgreSQL is stopped.
 * Such an impostor can ask the backend for a cleartext password, and the driver would send it. With
 * {@code requireAuth} the driver refuses cleartext password and MD5 authentication before it sends anything, so the
 * real server's SCRAM-SHA-256 (the PostgreSQL default since version 14) and password-less local methods keep working.
 * Set only for PostgreSQL connections: other drivers, such as the tests' H2, refuse unknown settings.
 */
@Configuration
public class DatabaseAuthConfig {

    /** The pgjdbc connection property, with the same meaning as libpq's require_auth. */
    public static final String REQUIRE_AUTH = "requireAuth";

    /** Every method except cleartext password and MD5. */
    public static final String ALLOWED_AUTH = "!password,!md5";

    @Bean
    public static BeanPostProcessor databaseAuthPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof HikariDataSource dataSource) {
                    restrict(dataSource);
                }
                return bean;
            }
        };
    }

    /** Adds the restriction to a PostgreSQL data source that has not started its pool yet. */
    static void restrict(HikariDataSource dataSource) {
        String url = dataSource.getJdbcUrl();
        if (url != null && url.startsWith("jdbc:postgresql:")) {
            dataSource.addDataSourceProperty(REQUIRE_AUTH, ALLOWED_AUTH);
        }
    }
}
