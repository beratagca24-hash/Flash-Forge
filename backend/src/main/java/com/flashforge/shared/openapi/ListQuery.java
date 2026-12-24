package com.flashforge.shared.openapi;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A list endpoint ({@code ApiSpecification.md} §6) whose query parameters are parsed by
 * {@link com.flashforge.shared.query.ListParameters}: the document gets {@code page}, {@code size} (1–100) and
 * {@code sort} with the allowed fields and the default order, read from the endpoint's
 * {@link com.flashforge.shared.query.ListDefinition}, so the two cannot drift apart. Each filter of the definition is
 * documented too; a method-level {@code @Parameter} of the same name gives its type and description. Documentation
 * only.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ListQuery {

    /** The class whose static {@value #DEFINITION_FIELD} field is the endpoint's list definition. */
    Class<?> definedBy();

    /** The name of the static {@code ListDefinition} field read from {@link #definedBy()}. */
    String DEFINITION_FIELD = "LIST";
}
