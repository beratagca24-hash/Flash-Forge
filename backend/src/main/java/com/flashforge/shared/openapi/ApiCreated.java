package com.flashforge.shared.openapi;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The handler method answers {@code 201 Created} with a {@code Location} header ({@code ApiSpecification.md} §2), not
 * {@code 200}: its {@code ResponseEntity} status is only known at run time. Documentation only.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ApiCreated {

    /** The {@code Location} template, e.g. {@code /api/v1/reservations/{reservationId}}. */
    String location();
}
