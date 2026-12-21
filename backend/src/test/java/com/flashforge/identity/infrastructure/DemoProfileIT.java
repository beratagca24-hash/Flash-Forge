package com.flashforge.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-012: the application starts with the {@code demo} profile and does not log the passwords. */
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles("demo")
@TestPropertySource(properties = {
        "FLASHFORGE_DEMO_CUSTOMER_PASSWORD=customer-secret-for-test",
        "FLASHFORGE_DEMO_ADMIN_PASSWORD=admin-secret-for-test"})
class DemoProfileIT extends PostgresIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void wiresTheSeederWithoutLoggingThePasswords(CapturedOutput output) {
        assertThat(context.getBeanNamesForType(DemoUserSeeder.class)).hasSize(1);
        assertThat(output.getAll()).doesNotContain("customer-secret-for-test", "admin-secret-for-test");
    }
}
