package com.flashforge.shared.openapi;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.access.WebInvocationPrivilegeEvaluator;

import com.flashforge.shared.error.ErrorCode;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.security.SecurityRequirement;

/**
 * Documents each operation's access rule and the error responses that follow from it. The rule is not written a
 * second time here: it is asked from the real security filter chain ({@link WebInvocationPrivilegeEvaluator}) for an
 * anonymous caller, a customer and an Admin, so the document cannot drift from {@code SecurityConfiguration}.
 *
 * <ul>
 *   <li>{@code security}: the session cookie unless the endpoint is public; the CSRF header on every unsafe method
 *       ({@code POST}, {@code PUT}, {@code PATCH}, {@code DELETE}), login included.</li>
 *   <li>{@value #ACCESS_EXTENSION}: {@code PUBLIC}, {@code AUTHENTICATED}, {@code CUSTOMER} or {@code ADMIN}; also at
 *       the start of the description.</li>
 *   <li>Errors: {@code 400 VALIDATION_FAILED} if there is any input, {@code 415} with a body, {@code 401} unless
 *       public, {@code 403 ACCESS_DENIED} for a role rule, {@code 403 CSRF_TOKEN_INVALID} for an unsafe method,
 *       {@code 500} and {@code 503 SERVICE_BUSY} everywhere.</li>
 * </ul>
 */
class AccessDocumentation implements OpenApiCustomizer {

    static final String ACCESS_EXTENSION = "x-access";

    private static final Set<PathItem.HttpMethod> SAFE_METHODS =
            Set.of(PathItem.HttpMethod.GET, PathItem.HttpMethod.HEAD, PathItem.HttpMethod.OPTIONS,
                    PathItem.HttpMethod.TRACE);

    private static final Authentication ANONYMOUS = new AnonymousAuthenticationToken("openapi", "anonymousUser",
            AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
    private static final Authentication CUSTOMER = UsernamePasswordAuthenticationToken.authenticated("customer",
            null, AuthorityUtils.createAuthorityList("ROLE_CUSTOMER"));
    private static final Authentication ADMIN = UsernamePasswordAuthenticationToken.authenticated("admin", null,
            AuthorityUtils.createAuthorityList("ROLE_ADMIN"));

    private final WebInvocationPrivilegeEvaluator privilegeEvaluator;

    AccessDocumentation(WebInvocationPrivilegeEvaluator privilegeEvaluator) {
        this.privilegeEvaluator = privilegeEvaluator;
    }

    @Override
    public void customise(OpenAPI openApi) {
        openApi.getPaths().forEach((path, item) -> {
            for (Map.Entry<PathItem.HttpMethod, Operation> entry : item.readOperationsMap().entrySet()) {
                document(path, entry.getKey(), entry.getValue());
            }
        });
    }

    private void document(String path, PathItem.HttpMethod method, Operation operation) {
        Access access = access(path, method);
        boolean unsafe = !SAFE_METHODS.contains(method);
        operation.addExtension(ACCESS_EXTENSION, access.name());
        String description = "Access: " + access.description()
                + (unsafe ? " CSRF: the X-XSRF-TOKEN header must repeat the XSRF-TOKEN cookie." : "");
        operation.setDescription(operation.getDescription() == null ? description
                : description + "\n\n" + operation.getDescription());

        SecurityRequirement requirement = new SecurityRequirement();
        if (access != Access.PUBLIC) {
            requirement.addList(OpenApiConfiguration.SESSION_SCHEME);
        }
        if (unsafe) {
            requirement.addList(OpenApiConfiguration.CSRF_SCHEME);
        }
        operation.setSecurity(requirement.isEmpty() ? List.of() : List.of(requirement));

        boolean hasInput = (operation.getParameters() != null && !operation.getParameters().isEmpty())
                || operation.getRequestBody() != null;
        if (hasInput) {
            ProblemResponses.add(operation, ErrorCode.VALIDATION_FAILED);
        }
        if (operation.getRequestBody() != null) {
            ProblemResponses.add(operation, ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        }
        if (access != Access.PUBLIC) {
            ProblemResponses.add(operation, ErrorCode.AUTHENTICATION_REQUIRED);
        }
        if (access == Access.ADMIN || access == Access.CUSTOMER) {
            ProblemResponses.add(operation, ErrorCode.ACCESS_DENIED);
        }
        if (unsafe) {
            ProblemResponses.add(operation, ErrorCode.CSRF_TOKEN_INVALID);
        }
        ProblemResponses.add(operation, ErrorCode.INTERNAL_ERROR, ErrorCode.SERVICE_BUSY);
    }

    /** Path variables are replaced by a UUID, as a real request would carry. */
    private Access access(String path, PathItem.HttpMethod method) {
        String uri = path.replaceAll("\\{[^/]+}", UUID.randomUUID().toString());
        return Access.of(allowed(uri, method, ANONYMOUS), allowed(uri, method, CUSTOMER),
                allowed(uri, method, ADMIN));
    }

    private boolean allowed(String uri, PathItem.HttpMethod method, Authentication authentication) {
        return privilegeEvaluator.isAllowed("", uri, method.name(), authentication);
    }
}
