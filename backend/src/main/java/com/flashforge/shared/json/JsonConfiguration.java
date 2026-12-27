package com.flashforge.shared.json;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.type.LogicalType;

/**
 * JSON input rules shared by the whole API ({@code ApiSpecification.md} §1).
 *
 * <p>Quantity-like fields are JSON integers: {@code 1.5}, {@code 1.0}, {@code "2"}, {@code ""} and
 * {@code true} are rejected ({@code 400 VALIDATION_FAILED}) instead of being converted. Only integer targets
 * are affected; money stays a JSON string that is read into {@code BigDecimal}.
 *
 * <p>An enum value is given by its name only. Jackson would otherwise also accept its position ({@code 1} or
 * {@code "1"}), so that a wrong value could change a product's status without an error.
 */
@Configuration(proxyBeanMethods = false)
class JsonConfiguration {

    @Bean
    JsonMapperBuilderCustomizer strictIntegerInput() {
        return builder -> builder.withCoercionConfig(LogicalType.Integer, config -> config
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }

    @Bean
    JsonMapperBuilderCustomizer enumsByNameOnly() {
        return builder -> builder.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }
}
