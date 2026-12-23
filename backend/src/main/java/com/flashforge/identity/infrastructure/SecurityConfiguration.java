package com.flashforge.identity.infrastructure;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * The security filter chain (ADR-012, SEC-002). Inside {@code /api} everything needs a session unless listed
 * here; every controller of the application therefore belongs under {@code /api/v1}. Outside it only the
 * actuator and the error page exist. On the actuator only health (without details) is public; every other path,
 * {@code /actuator/metrics} included (OPS-002), needs an {@code ADMIN} session, so an endpoint exposed later is
 * never public by accident, and an anonymous caller cannot tell which endpoints exist.
 *
 * <p>Login and logout are endpoints of their own (SEC-003), not the filters of Spring Security.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    CookieCsrfTokenRepository csrfTokenRepository() {
        return CookieCsrfTokenRepository.withHttpOnlyFalse();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** Email and password against the {@code users} table; the hash format is {@code {bcrypt}...}. */
    @Bean
    AuthenticationManager authenticationManager(UserDetailsService accounts) {
        return new ProviderManager(new DaoAuthenticationProvider(accounts));
    }

    /** What login does to the session: change its ID and drop the CSRF token of before. */
    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(CookieCsrfTokenRepository csrfTokenRepository) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokenRepository)));
    }

    /** What logout does: end the session and drop its CSRF token. */
    @Bean
    LogoutHandler logoutHandler(CookieCsrfTokenRepository csrfTokenRepository) {
        return new CompositeLogoutHandler(
                new SecurityContextLogoutHandler(), new CsrfLogoutHandler(csrfTokenRepository));
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            CookieCsrfTokenRepository csrfTokenRepository, SecurityContextRepository contextRepository,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) throws Exception {
        return http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/products/**", "/api/v1/campaigns/**",
                                "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                        // Only customers buy; an ADMIN session is refused before any idempotency claim or write.
                        .requestMatchers(HttpMethod.POST, "/api/v1/reservations").hasRole("CUSTOMER")
                        .requestMatchers("/api/**").authenticated()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator", "/actuator/**").hasRole("ADMIN")
                        .anyRequest().permitAll())
                // CookieCsrfTokenRepository with the request handling the reference recommends for SPAs.
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokenRepository))
                .securityContext(context -> context.securityContextRepository(contextRepository))
                // A rejected anonymous request must not create a session row just to remember its URL.
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .logout(AbstractHttpConfigurer::disable)
                // Rejections take the same path as every other error, so they have the same format.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, failure) ->
                                exceptionResolver.resolveException(request, response, null, failure))
                        .accessDeniedHandler((request, response, failure) ->
                                exceptionResolver.resolveException(request, response, null, failure)))
                .build();
    }
}
