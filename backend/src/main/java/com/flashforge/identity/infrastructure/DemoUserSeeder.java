package com.flashforge.identity.infrastructure;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the demo accounts at startup, only with the {@code demo} profile (DatabaseDesign.md §3.14).
 * The passwords come from the environment; none is stored in the repository. An existing account is left
 * as it is, so restarting changes nothing.
 */
@Component
@Profile("demo")
class DemoUserSeeder implements ApplicationRunner {

    static final String CUSTOMER_EMAIL = "customer@flashforge.local";
    static final String ADMIN_EMAIL = "admin@flashforge.local";

    private final JdbcClient jdbcClient;
    private final String customerPassword;
    private final String adminPassword;
    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    DemoUserSeeder(JdbcClient jdbcClient,
            @Value("${FLASHFORGE_DEMO_CUSTOMER_PASSWORD}") String customerPassword,
            @Value("${FLASHFORGE_DEMO_ADMIN_PASSWORD}") String adminPassword) {
        if (customerPassword.isBlank() || adminPassword.isBlank()) {
            throw new IllegalStateException("Demo passwords must not be blank");
        }
        this.jdbcClient = jdbcClient;
        this.customerPassword = customerPassword;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        create(CUSTOMER_EMAIL, customerPassword, "Demo Customer", "CUSTOMER");
        create(ADMIN_EMAIL, adminPassword, "Demo Admin", "ADMIN");
    }

    private void create(String email, String password, String displayName, String role) {
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        VALUES (:id, :email, :passwordHash, :displayName, :role)
                        ON CONFLICT ((lower(email))) DO NOTHING
                        """)
                .param("id", UUID.randomUUID())
                .param("email", email)
                .param("passwordHash", passwordEncoder.encode(password))
                .param("displayName", displayName)
                .param("role", role)
                .update();
    }
}
