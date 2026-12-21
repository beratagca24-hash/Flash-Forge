package com.flashforge.identity.infrastructure;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Repository;

import com.flashforge.identity.application.AuthenticatedUser;
import com.flashforge.identity.domain.Role;

/** Loads accounts for login, by email and ignoring case. */
@Repository
class UserAccountRepository implements UserDetailsService {

    private final JdbcClient jdbcClient;

    UserAccountRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public AuthenticatedUser loadUserByUsername(String email) {
        return jdbcClient.sql("""
                        SELECT id, email, display_name, role, enabled, password_hash
                          FROM users
                         WHERE lower(email) = lower(:email)
                        """)
                .param("email", email)
                .query((row, number) -> new AuthenticatedUser(
                        row.getObject("id", UUID.class),
                        row.getString("email"),
                        row.getString("display_name"),
                        Role.valueOf(row.getString("role")),
                        row.getBoolean("enabled"),
                        row.getString("password_hash")))
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }
}
