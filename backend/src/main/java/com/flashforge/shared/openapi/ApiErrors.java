package com.flashforge.shared.openapi;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.flashforge.shared.error.ErrorCode;

/**
 * The endpoint-specific error codes of a handler method ({@code ApiSpecification.md} §7), documented as Problem
 * Details responses under their HTTP status. Codes every endpoint of a kind can return (validation, authentication,
 * access, CSRF, media type, service busy, internal error) are added from the endpoint's access rule and need not be
 * listed. Documentation only: it changes no behaviour.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ApiErrors {

    ErrorCode[] value();
}
