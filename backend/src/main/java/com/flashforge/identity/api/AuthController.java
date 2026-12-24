package com.flashforge.identity.api;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.identity.application.AuthenticatedUser;
import com.flashforge.identity.application.CurrentUser;
import com.flashforge.identity.domain.InvalidCredentialsException;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.openapi.ApiErrors;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Login, logout and the current user ({@code ApiSpecification.md} §3). */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository contextRepository;
    private final LogoutHandler logoutHandler;
    private final CurrentUser currentUser;

    AuthController(AuthenticationManager authenticationManager, SessionAuthenticationStrategy sessionStrategy,
            SecurityContextRepository contextRepository, LogoutHandler logoutHandler, CurrentUser currentUser) {
        this.authenticationManager = authenticationManager;
        this.sessionStrategy = sessionStrategy;
        this.contextRepository = contextRepository;
        this.logoutHandler = logoutHandler;
        this.currentUser = currentUser;
    }

    /** Reading the token is what makes Spring Security send the {@code XSRF-TOKEN} cookie. */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void csrf(CsrfToken token) {
        token.getToken();
    }

    @PostMapping("/login")
    @ApiErrors(ErrorCode.INVALID_CREDENTIALS)
    UserResponse login(@RequestBody LoginRequest login, HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = authenticate(login);
        // New session ID (no fixation) and new CSRF token, then keep the context in that session.
        sessionStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        return UserResponse.of((AuthenticatedUser) authentication.getPrincipal());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        logoutHandler.logout(request, response, authentication);
    }

    @GetMapping("/me")
    UserResponse me() {
        return UserResponse.of(currentUser.require());
    }

    private Authentication authenticate(LoginRequest login) {
        if (login.email() == null || login.email().isBlank() || login.password() == null
                || login.password().isEmpty()) {
            throw new InvalidCredentialsException();
        }
        try {
            return authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(login.email(), login.password()));
        } catch (BadCredentialsException | AccountStatusException rejected) {
            throw new InvalidCredentialsException();
        } catch (InternalAuthenticationServiceException failure) {
            // A database failure while loading the account is not a wrong password; keep its own handling.
            if (failure.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw failure;
        }
    }

    record LoginRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1) String email,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, format = "password") String password) {

        @Override
        public String toString() {
            return "LoginRequest[redacted]";
        }
    }

    record UserResponse(UUID id, String email, String displayName,
            @Schema(allowableValues = {"CUSTOMER", "ADMIN"}) String role) {

        static UserResponse of(AuthenticatedUser user) {
            return new UserResponse(user.id(), user.email(), user.displayName(), user.role().name());
        }
    }
}
