package com.flashforge.shared.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * BE-004: the OpenAPI document generated from the real controllers and DTOs ({@code GET /v3/api-docs}, test
 * profile). Every controller endpoint is in it, with its access rule, the session and CSRF schemes, the
 * {@code Idempotency-Key} header, {@code Location} on {@code 201}, money as strings, the Problem Details errors with
 * their codes, the validation constraints and the list parameters of each list definition. Runs in CI with
 * {@code ./mvnw verify}, so the document cannot silently drift from the code.
 */
class OpenApiDocumentIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> UNSAFE_METHODS = Set.of("post", "put", "patch", "delete");
    /** Raised by the framework for any path, not by an endpoint; documented in the Problem schema only. */
    private static final Set<ErrorCode> FRAMEWORK_ONLY_CODES =
            Set.of(ErrorCode.RESOURCE_NOT_FOUND, ErrorCode.METHOD_NOT_ALLOWED, ErrorCode.NOT_ACCEPTABLE);

    @LocalServerPort
    private int port;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private ApiClient client;
    private JsonNode document;

    @BeforeEach
    void fetchDocument() {
        client = new ApiClient(port);
        HttpResponse<String> response = client.get("/v3/api-docs");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        document = JSON.readTree(response.body());
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @Test
    void theDocumentIsOpenApi3AndOnlyDescribesTheApi() {
        assertThat(document.get("openapi").asString()).startsWith("3.");
        assertThat(document.get("info").get("title").asString()).isEqualTo("FlashForge API");
        assertThat(document.get("paths").propertyNames()).allMatch(path -> path.startsWith("/api/v1/"));
    }

    /** Compared with the handler methods Spring MVC really serves, in both directions. */
    @Test
    void everyControllerEndpointIsDocumentedAndNothingElse() {
        Set<String> served = new TreeSet<>();
        for (RequestMappingInfo info : apiMappings().keySet()) {
            assertThat(info.getMethodsCondition().getMethods()).as(info.toString()).isNotEmpty();
            for (String pattern : info.getPatternValues()) {
                info.getMethodsCondition().getMethods()
                        .forEach(method -> served.add(method.name().toLowerCase(Locale.ROOT) + " " + pattern));
            }
        }

        assertThat(documentedOperations()).isEqualTo(served);
        assertThat(served).contains("get /api/v1/products", "get /api/v1/products/{productId}",
                "get /api/v1/campaigns/active", "get /api/v1/campaigns/{campaignId}", "post /api/v1/reservations",
                "post /api/v1/orders", "post /api/v1/auth/login", "post /api/v1/admin/products");
    }

    @Test
    void operationIdsAreUnique() {
        List<String> ids = new ArrayList<>();
        forEachOperation((key, operation) -> ids.add(operation.get("operationId").asString()));

        assertThat(ids).doesNotHaveDuplicates().contains("productList", "campaignActive", "reservationCreate");
    }

    @Test
    void theSessionCookieAndTheCsrfHeaderAreSecuritySchemes() {
        JsonNode schemes = document.get("components").get("securitySchemes");

        assertThat(schemes.get("session").get("type").asString()).isEqualTo("apiKey");
        assertThat(schemes.get("session").get("in").asString()).isEqualTo("cookie");
        assertThat(schemes.get("session").get("name").asString()).isEqualTo("SESSION");
        assertThat(schemes.get("csrf").get("type").asString()).isEqualTo("apiKey");
        assertThat(schemes.get("csrf").get("in").asString()).isEqualTo("header");
        assertThat(schemes.get("csrf").get("name").asString()).isEqualTo("X-XSRF-TOKEN");
    }

    /**
     * The access rule of every operation, as {@code ApiSpecification.md} §1, §3, §5 state it: the session unless
     * public, the CSRF header on every unsafe method, {@code ADMIN} on {@code /admin}, {@code CUSTOMER} on
     * {@code POST /reservations}.
     */
    @Test
    void everyOperationDocumentsItsAccessRuleAndItsSecurity() {
        forEachOperation((key, operation) -> {
            String method = key.substring(0, key.indexOf(' '));
            String path = key.substring(key.indexOf(' ') + 1);
            String expected = expectedAccess(method, path);
            assertThat(operation.get("x-access").asString()).as(key).isEqualTo(expected);
            assertThat(operation.get("description").asString()).as(key).startsWith("Access: ");

            Set<String> schemes = new HashSet<>();
            operation.get("security").forEach(requirement -> schemes.addAll(requirement.propertyNames()));
            Set<String> expectedSchemes = new HashSet<>();
            if (!expected.equals("PUBLIC")) {
                expectedSchemes.add("session");
            }
            if (UNSAFE_METHODS.contains(method)) {
                expectedSchemes.add("csrf");
            }
            assertThat(schemes).as(key).isEqualTo(expectedSchemes);
            assertThat(operation.get("security").size()).as(key).isLessThanOrEqualTo(1);

            Set<String> codes = errorCodes(operation);
            assertThat(codes.contains("AUTHENTICATION_REQUIRED")).as(key).isEqualTo(!expected.equals("PUBLIC"));
            assertThat(codes.contains("ACCESS_DENIED")).as(key)
                    .isEqualTo(expected.equals("ADMIN") || expected.equals("CUSTOMER"));
            assertThat(codes.contains("CSRF_TOKEN_INVALID")).as(key).isEqualTo(UNSAFE_METHODS.contains(method));
            assertThat(codes).as(key).contains("SERVICE_BUSY", "INTERNAL_ERROR");
        });
    }

    @Test
    void exactlyTheIdempotentCommandsRequireAnIdempotencyKey() {
        Set<String> withKey = new TreeSet<>();
        forEachOperation((key, operation) -> {
            for (JsonNode parameter : array(operation.get("parameters"))) {
                if (parameter.get("in").asString().equals("header")
                        && parameter.get("name").asString().equals("Idempotency-Key")) {
                    withKey.add(key);
                    assertThat(parameter.get("required").asBoolean()).as(key).isTrue();
                    assertThat(parameter.get("schema").get("pattern").asString())
                            .isEqualTo("^[A-Za-z0-9_-]{1,255}$");
                    assertThat(parameter.get("schema").get("maxLength").asInt()).isEqualTo(255);
                    assertThat(errorCodes(operation)).as(key).contains("IDEMPOTENCY_KEY_MISSING",
                            "IDEMPOTENCY_KEY_INVALID", "IDEMPOTENCY_KEY_REUSED");
                    JsonNode success = successResponse(operation);
                    assertThat(success.get("headers").has("Idempotent-Replayed")).as(key).isTrue();
                }
            }
        });

        assertThat(withKey).containsExactly("post /api/v1/admin/inventory/{productId}/adjustments",
                "post /api/v1/orders", "post /api/v1/reservations");
    }

    @Test
    void creationsAnswer201WithALocationHeader() {
        Map<String, String> created = Map.of(
                "post /api/v1/reservations", "/api/v1/reservations/{reservationId}",
                "post /api/v1/orders", "/api/v1/orders/{orderId}",
                "post /api/v1/admin/products", "/api/v1/products/{productId}",
                "post /api/v1/admin/campaigns", "/api/v1/admin/campaigns/{campaignId}");

        forEachOperation((key, operation) -> {
            JsonNode responses = operation.get("responses");
            if (created.containsKey(key)) {
                assertThat(responses.has("200")).as(key).isFalse();
                JsonNode location = responses.get("201").get("headers").get("Location");
                assertThat(location.get("required").asBoolean()).isTrue();
                assertThat(location.get("schema").get("example").asString()).isEqualTo(created.get(key));
                assertThat(document.get("paths").path(created.get(key)).has("get"))
                        .as(key + ": Location must point to a documented GET").isTrue();
                assertThat(responses.get("201").get("content").get("application/json").get("schema").has("$ref"))
                        .as(key).isTrue();
            } else {
                assertThat(responses.has("201")).as(key).isFalse();
            }
        });
    }

    /** Every BigDecimal of the API is an amount, documented as a JSON string ({@code ApiSpecification.md} §1). */
    @Test
    void moneyIsAStringEverywhere() {
        JsonNode schemas = document.get("components").get("schemas");
        List<String> numbers = new ArrayList<>();
        for (String name : schemas.propertyNames()) {
            JsonNode properties = schemas.get(name).get("properties");
            if (properties == null) {
                continue;
            }
            for (String property : properties.propertyNames()) {
                if ("number".equals(properties.get(property).path("type").asString(""))) {
                    numbers.add(name + "." + property);
                }
            }
        }

        assertThat(numbers).isEmpty();
        assertMoney("ProductListItemView", "unitPrice");
        assertMoney("ProductDetailsView", "unitPrice");
        assertMoney("StorefrontCampaignOffer", "unitPrice");
        assertMoney("StorefrontCampaignOffer", "salePrice");
        assertMoney("ReservationItem", "unitPrice");
        assertMoney("OrderItem", "unitPrice");
        assertMoney("OrderItem", "lineTotal");
        assertMoney("OrderDetailsView", "totalAmount");
        assertMoney("CreateProductRequest", "unitPrice");
        assertMoney("OfferRequest", "salePrice");
    }

    /** The storefront campaign never shows the stored status or DRAFT (CAM-004). */
    @Test
    void theStorefrontCampaignSchemaHasNoAdminField() {
        JsonNode campaign = document.get("components").get("schemas").get("StorefrontCampaignView");

        assertThat(campaign.get("properties").propertyNames())
                .containsExactlyInAnyOrder("id", "name", "startsAt", "endsAt", "effectiveStatus", "offers");
        assertThat(strings(campaign.get("properties").get("effectiveStatus").get("enum")))
                .containsExactlyInAnyOrder("SCHEDULED", "ACTIVE", "ENDED");
        assertThat(document.get("components").get("schemas").get("ProductDetailsView").get("properties")
                .propertyNames()).doesNotContain("onHand", "reserved", "available", "createdAt", "updatedAt");
    }

    @Test
    void theManualReconciliationSchemaListsOnlyTheOutcomesTheApiReturns() {
        JsonNode view = document.get("components").get("schemas").get("ManualReconciliationView");
        assertThat(strings(view.get("properties").get("outcome").get("enum")))
                .containsExactlyInAnyOrder("SUCCEEDED", "FAILED", "VOIDED", "STILL_UNKNOWN");
    }

    @Test
    void theProblemSchemaListsTheWholeErrorCatalog() {
        JsonNode problem = document.get("components").get("schemas").get("Problem");

        assertThat(problem.get("properties").propertyNames()).contains("type", "title", "status", "detail",
                "instance", "code", "correlationId");
        assertThat(strings(problem.get("properties").get("code").get("enum")))
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(ErrorCode.values()).map(ErrorCode::name).toList());
        assertThat(strings(problem.get("required"))).contains("type", "title", "status", "code", "correlationId");
    }

    /** Each documented code sits under its own status; every endpoint-raised code is documented somewhere. */
    @Test
    void errorResponsesUseTheProblemSchemaUnderTheRightStatus() {
        Set<String> documented = new HashSet<>();
        forEachOperation((key, operation) -> {
            JsonNode responses = operation.get("responses");
            for (String status : responses.propertyNames()) {
                JsonNode response = responses.get(status);
                if (!response.has("x-error-codes")) {
                    assertThat(status).as(key).startsWith("2");
                    continue;
                }
                assertThat(response.get("content").get("application/problem+json").get("schema").get("$ref")
                        .asString()).isEqualTo("#/components/schemas/Problem");
                for (String code : strings(response.get("x-error-codes"))) {
                    assertThat(String.valueOf(ErrorCode.valueOf(code).status())).as(key + " " + code)
                            .isEqualTo(status);
                    documented.add(code);
                }
                if (status.equals("503")) {
                    assertThat(response.get("headers").has("Retry-After")).isTrue();
                }
            }
        });

        Set<String> expected = Arrays.stream(ErrorCode.values()).filter(code -> !FRAMEWORK_ONLY_CODES.contains(code))
                .map(ErrorCode::name).collect(Collectors.toSet());
        assertThat(documented).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(errorCodes(operation("get", "/api/v1/products/{productId}"))).contains("PRODUCT_NOT_FOUND");
        assertThat(errorCodes(operation("get", "/api/v1/campaigns/{campaignId}"))).contains("CAMPAIGN_NOT_FOUND");
        assertThat(errorCodes(operation("post", "/api/v1/reservations"))).contains("INSUFFICIENT_STOCK",
                "CUSTOMER_LIMIT_EXCEEDED", "CAMPAIGN_NOT_ACTIVE", "PRODUCT_NOT_IN_CAMPAIGN");
        assertThat(errorCodes(operation("post", "/api/v1/auth/login"))).contains("INVALID_CREDENTIALS");
    }

    @Test
    void requestBodiesDocumentTheirValidationRules() {
        JsonNode schemas = document.get("components").get("schemas");

        JsonNode product = schemas.get("CreateProductRequest");
        assertThat(strings(product.get("required"))).containsExactlyInAnyOrder("sku", "name", "unitPrice",
                "currency");
        assertThat(product.get("properties").get("sku").get("minLength").asInt()).isEqualTo(1);
        assertThat(product.get("properties").get("sku").get("maxLength").asInt()).isEqualTo(64);
        assertThat(product.get("properties").get("name").get("maxLength").asInt()).isEqualTo(200);
        assertThat(product.get("properties").get("currency").get("pattern").asString()).isEqualTo("^[A-Z]{3}$");

        JsonNode reservation = schemas.get("CreateReservationRequest");
        assertThat(strings(reservation.get("required"))).containsExactlyInAnyOrder("campaignId", "items");
        assertThat(reservation.get("properties").get("items").get("minItems").asInt()).isEqualTo(1);
        assertThat(reservation.get("properties").get("items").get("maxItems").asInt()).isEqualTo(1);
        assertThat(schemas.get("ItemRequest").get("properties").get("quantity").get("minimum").asInt()).isEqualTo(1);

        JsonNode adjustment = schemas.get("AdjustmentBody");
        assertThat(strings(adjustment.get("required"))).containsExactlyInAnyOrder("delta", "reason");
        assertThat(adjustment.get("properties").get("reason").get("maxLength").asInt()).isEqualTo(500);
        assertThat(schemas.get("OfferRequest").get("properties").get("maxQuantityPerCustomer").get("minimum")
                .asInt()).isEqualTo(1);
        assertThat(strings(schemas.get("LoginRequest").get("required")))
                .containsExactlyInAnyOrder("email", "password");
    }

    /**
     * Each list endpoint documents exactly {@code page}, {@code size} (≤ 100), {@code sort} and the filters of its
     * {@link ListDefinition}, which {@code ListParameters} enforces at run time.
     */
    @Test
    void listEndpointsDocumentTheirListDefinition() throws ReflectiveOperationException {
        int lists = 0;
        for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : apiMappings().entrySet()) {
            ListQuery listQuery = mapping.getValue().getMethodAnnotation(ListQuery.class);
            boolean takesQueryMap = Arrays.stream(mapping.getValue().getMethodParameters())
                    .anyMatch(parameter -> Map.class.isAssignableFrom(parameter.getParameterType()));
            assertThat(listQuery != null).as(mapping.getKey().toString()).isEqualTo(takesQueryMap);
            if (listQuery == null) {
                continue;
            }
            lists++;
            Field field = listQuery.definedBy().getDeclaredField(ListQuery.DEFINITION_FIELD);
            field.setAccessible(true);
            ListDefinition definition = (ListDefinition) field.get(null);
            String path = mapping.getKey().getPatternValues().iterator().next();
            JsonNode operation = operation("get", path);

            Map<String, JsonNode> parameters = new HashMap<>();
            array(operation.get("parameters")).forEach(parameter -> {
                assertThat(parameter.get("in").asString()).isEqualTo("query");
                assertThat(parameter.get("required").asBoolean()).isFalse();
                parameters.put(parameter.get("name").asString(), parameter);
            });
            Set<String> expected = new HashSet<>(definition.filters());
            expected.addAll(Set.of("page", "size", "sort"));
            assertThat(parameters.keySet()).as(path).isEqualTo(expected);
            assertThat(parameters.get("size").get("schema").get("maximum").asInt()).isEqualTo(100);
            Set<String> sortValues = new HashSet<>(strings(parameters.get("sort").get("schema").get("enum")));
            for (String sortField : definition.sortFields()) {
                assertThat(sortValues).as(path).contains(sortField, sortField + ",asc", sortField + ",desc");
            }
            assertThat(sortValues).hasSize(definition.sortFields().size() * 3);
        }

        assertThat(lists).isEqualTo(7);
        assertThat(operation("get", "/api/v1/products").get("parameters").findValues("name").stream()
                .map(JsonNode::asString)).contains("q");
    }

    /** Two DTO classes with one simple name would silently share a schema; each schema name has one class. */
    @Test
    void everyDtoHasItsOwnSchemaName() {
        Map<String, Set<Class<?>>> classesByName = new HashMap<>();
        Set<Class<?>> seen = new HashSet<>();
        for (HandlerMethod handler : apiMappings().values()) {
            collect(handler.getMethod().getGenericReturnType(), seen);
            for (MethodParameter parameter : handler.getMethodParameters()) {
                if (parameter.hasParameterAnnotation(RequestBody.class)) {
                    collect(parameter.getGenericParameterType(), seen);
                }
            }
        }
        for (Class<?> type : seen) {
            Schema schema = type.getAnnotation(Schema.class);
            String name = schema != null && !schema.name().isEmpty() ? schema.name() : type.getSimpleName();
            classesByName.computeIfAbsent(name, ignored -> new HashSet<>()).add(type);
        }

        assertThat(classesByName).allSatisfy((name, classes) -> assertThat(classes).as(name).hasSize(1));
        assertThat(classesByName).containsKeys("ReservationItem", "OrderItem", "StorefrontCampaignOffer");
        assertThat(document.get("components").get("schemas").propertyNames()).contains("ReservationItem",
                "OrderItem", "StorefrontCampaignOffer");
    }

    @Test
    void swaggerUiIsServedInTheTestProfile() {
        HttpResponse<String> response = client.get("/swagger-ui/index.html");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("swagger-ui");
    }

    // ---- helpers ----

    private Map<RequestMappingInfo, HandlerMethod> apiMappings() {
        Map<RequestMappingInfo, HandlerMethod> mappings = new HashMap<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            if (info.getPatternValues().stream().anyMatch(pattern -> pattern.startsWith("/api/"))) {
                mappings.put(info, handler);
            }
        });
        return mappings;
    }

    private Set<String> documentedOperations() {
        Set<String> operations = new TreeSet<>();
        forEachOperation((key, operation) -> operations.add(key));
        return operations;
    }

    private void forEachOperation(java.util.function.BiConsumer<String, JsonNode> action) {
        JsonNode paths = document.get("paths");
        for (String path : paths.propertyNames()) {
            JsonNode item = paths.get(path);
            for (String method : item.propertyNames()) {
                if (Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace").contains(method)) {
                    action.accept(method + " " + path, item.get(method));
                }
            }
        }
    }

    private JsonNode operation(String method, String path) {
        JsonNode operation = document.get("paths").get(path).get(method);
        assertThat(operation).as(method + " " + path).isNotNull();
        return operation;
    }

    private static String expectedAccess(String method, String path) {
        if (path.startsWith("/api/v1/admin/")) {
            return "ADMIN";
        }
        if (method.equals("post") && path.equals("/api/v1/reservations")) {
            return "CUSTOMER";
        }
        boolean publicRead = method.equals("get") && (path.startsWith("/api/v1/products")
                || path.startsWith("/api/v1/campaigns") || path.equals("/api/v1/auth/csrf"));
        if (publicRead || (method.equals("post") && path.equals("/api/v1/auth/login"))) {
            return "PUBLIC";
        }
        return "AUTHENTICATED";
    }

    private static Set<String> errorCodes(JsonNode operation) {
        Set<String> codes = new HashSet<>();
        operation.get("responses").forEach(response -> codes.addAll(strings(response.get("x-error-codes"))));
        return codes;
    }

    private static JsonNode successResponse(JsonNode operation) {
        for (String status : operation.get("responses").propertyNames()) {
            if (status.startsWith("2")) {
                return operation.get("responses").get(status);
            }
        }
        throw new AssertionError("No 2xx response");
    }

    private void assertMoney(String schema, String property) {
        JsonNode node = document.get("components").get("schemas").get(schema).get("properties").get(property);
        assertThat(node).as(schema + "." + property).isNotNull();
        assertThat(node.get("type").asString()).as(schema + "." + property).isEqualTo("string");
        assertThat(node.get("format").asString()).isEqualTo("decimal");
    }

    private static List<JsonNode> array(JsonNode node) {
        List<JsonNode> items = new ArrayList<>();
        if (node != null) {
            node.forEach(items::add);
        }
        return items;
    }

    private static List<String> strings(JsonNode node) {
        return array(node).stream().map(JsonNode::asString).toList();
    }

    /** The application's DTO classes reachable from a type: generic arguments, record components, nested lists. */
    private static void collect(Type type, Set<Class<?>> seen) {
        if (type instanceof ParameterizedType parameterized) {
            collect(parameterized.getRawType(), seen);
            for (Type argument : parameterized.getActualTypeArguments()) {
                collect(argument, seen);
            }
            return;
        }
        if (!(type instanceof Class<?> raw) || !raw.getName().startsWith("com.flashforge.") || raw.isEnum()) {
            return;
        }
        if (raw.getTypeParameters().length == 0 && !seen.add(raw)) {
            return;
        }
        if (raw.isRecord()) {
            for (RecordComponent component : raw.getRecordComponents()) {
                collect(component.getGenericType(), seen);
            }
        }
    }
}
