package com.flashforge.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-012: the users table, the Spring Session schema and the demo seed. */
class IdentitySchemaIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcIndexedSessionRepository sessionRepository;

    @Autowired
    private ApplicationContext context;

    @Test
    void emailIsUniqueIgnoringCase() {
        insertUser("person@example.test", "CUSTOMER");

        assertThatThrownBy(() -> insertUser("Person@Example.TEST", "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_users_email");
    }

    @Test
    void roleIsLimitedToCustomerAndAdmin() {
        assertThatThrownBy(() -> insertUser("person@example.test", "OPERATOR"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_users_role");
    }

    @Test
    void theSessionSchemaWorksWithTheSpringSessionVersionInUse() {
        saveFindAndDelete(sessionRepository);

        assertThat(jdbcClient.sql("SELECT count(*) FROM spring_session_attributes").query(Long.class).single())
                .isZero();
    }

    @Test
    void sessionsExpireAfterThirtyIdleMinutes() {
        assertThat(idleTimeoutOfANewSession(sessionRepository)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void noDemoUsersAreSeededWithoutTheDemoProfile() {
        assertThat(context.getBeanNamesForType(DemoUserSeeder.class)).isEmpty();
    }

    @Test
    void theDemoSeedCreatesOneCustomerAndOneAdminAndCanRunAgain() {
        DemoUserSeeder seeder = new DemoUserSeeder(jdbcClient, "customer-test-password", "admin-test-password");

        seeder.run(null);
        seeder.run(null);

        assertThat(jdbcClient.sql("SELECT role || ':' || email FROM users ORDER BY role").query(String.class).list())
                .containsExactly("ADMIN:admin@flashforge.local", "CUSTOMER:customer@flashforge.local");
        String hash = jdbcClient.sql("SELECT password_hash FROM users WHERE role = 'ADMIN'")
                .query(String.class).single();
        assertThat(hash).startsWith("{bcrypt}");
        assertThat(PasswordEncoderFactories.createDelegatingPasswordEncoder().matches("admin-test-password", hash))
                .isTrue();
    }

    @Test
    void theDemoSeedRefusesABlankPassword() {
        assertThatThrownBy(() -> new DemoUserSeeder(jdbcClient, " ", "admin-test-password"))
                .isInstanceOf(IllegalStateException.class);
    }

    private <S extends Session> void saveFindAndDelete(SessionRepository<S> repository) {
        S session = repository.createSession();
        session.setAttribute("greeting", "hello");
        repository.save(session);

        S found = repository.findById(session.getId());
        assertThat(found).isNotNull();
        assertThat(found.<String>getAttribute("greeting")).isEqualTo("hello");

        repository.deleteById(session.getId());
        assertThat(repository.findById(session.getId())).isNull();
    }

    private <S extends Session> Duration idleTimeoutOfANewSession(SessionRepository<S> repository) {
        return repository.createSession().getMaxInactiveInterval();
    }

    private void insertUser(String email, String role) {
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        VALUES (:id, :email, '{noop}x', 'Test user', :role)
                        """)
                .param("id", UUID.randomUUID())
                .param("email", email)
                .param("role", role)
                .update();
    }
}
