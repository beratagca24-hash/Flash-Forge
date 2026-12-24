package com.flashforge.shared.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

/** BE-004 rules of the OpenAPI document that need no running application. */
class OpenApiConfigurationTest {

    @Test
    void theDocumentIsNeverServedWithTheProdProfile() {
        assertThatThrownBy(() -> OpenApiConfiguration.refuseInProduction(new String[] {"api-docs", "prod"}))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OpenApiConfiguration.refuseInProduction(new String[] {"prod", "api-docs"}))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> OpenApiConfiguration.refuseInProduction(new String[] {"demo", "api-docs"}))
                .doesNotThrowAnyException();
        assertThatCode(() -> OpenApiConfiguration.refuseInProduction(new String[0])).doesNotThrowAnyException();
    }

    @Test
    void theAccessRuleFollowsWhoMayCall() {
        assertThat(Access.of(true, true, true)).isEqualTo(Access.PUBLIC);
        assertThat(Access.of(false, true, true)).isEqualTo(Access.AUTHENTICATED);
        assertThat(Access.of(false, false, true)).isEqualTo(Access.ADMIN);
        assertThat(Access.of(false, true, false)).isEqualTo(Access.CUSTOMER);
        assertThatThrownBy(() -> Access.of(false, false, false)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theOperationIdIsTheControllerAndTheMethod() throws NoSuchMethodException {
        HandlerMethod handler = new HandlerMethod(new SampleAdminThingController(),
                SampleAdminThingController.class.getDeclaredMethod("putProduct"));

        assertThat(HandlerDocumentation.operationId(handler)).isEqualTo("sampleAdminThingPutProduct");
    }

    static class SampleAdminThingController {

        void putProduct() {
        }
    }
}
