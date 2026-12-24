package com.flashforge.shared.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

/**
 * BE-004 security boundary: with the {@code prod} profile there is no OpenAPI document and no Swagger UI, even after
 * the {@code test} profile turned them on (the {@code prod} profile comes later and wins).
 */
@ActiveProfiles("prod")
class ProductionApiDocsIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config", "/swagger-ui.html",
            "/swagger-ui/index.html"})
    void noApiDocumentationIsServedInProduction(String path) {
        try (ApiClient client = new ApiClient(port)) {
            assertThat(client.get(path).statusCode()).isEqualTo(404);
        }
    }
}
