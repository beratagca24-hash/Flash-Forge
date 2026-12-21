package com.flashforge.identity.application;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The only source of the caller's identity (ADR-012). A customer ID sent by the client is never used.
 *
 * <p>Ownership rule: a repository method that reads or changes a customer's data takes the principal ID as a
 * parameter and puts {@code customer_id = :principalId} in its WHERE clause. A row that does not match is
 * reported as not found, not as forbidden.
 */
@Component
public class CurrentUser {

    /** @throws org.springframework.security.core.AuthenticationException if nobody is logged in */
    public AuthenticatedUser require() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        throw new AuthenticationCredentialsNotFoundException("No authenticated user");
    }
}
