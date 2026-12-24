package com.flashforge.shared.openapi;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;

import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentResult;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.SortOrder;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;

/**
 * What one handler method adds to its operation: a stable {@code operationId}, the list query parameters
 * ({@link ListQuery}), the endpoint-specific error codes ({@link ApiErrors}), {@code 201} with {@code Location}
 * ({@link ApiCreated}) and the {@code Idempotency-Key} rules ({@code ApiSpecification.md} §1.1).
 */
class HandlerDocumentation implements OperationCustomizer {

    static final String IDEMPOTENCY_KEY_PATTERN = "^[A-Za-z0-9_-]{1,255}$";

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        operation.setOperationId(operationId(handlerMethod));
        ListQuery listQuery = handlerMethod.getMethodAnnotation(ListQuery.class);
        if (listQuery != null) {
            removeRawQueryMap(operation, handlerMethod);
            documentListQuery(operation, definition(listQuery));
        }
        ApiErrors errors = handlerMethod.getMethodAnnotation(ApiErrors.class);
        if (errors != null) {
            ProblemResponses.add(operation, errors.value());
        }
        ApiCreated created = handlerMethod.getMethodAnnotation(ApiCreated.class);
        if (created != null) {
            documentCreated(operation, created);
        }
        documentIdempotencyKey(operation);
        return operation;
    }

    /** {@code ReservationController.create} → {@code reservationCreate}; unique, as handler names are per class. */
    static String operationId(HandlerMethod handlerMethod) {
        String controller = handlerMethod.getBeanType().getSimpleName().replaceFirst("Controller$", "");
        String method = handlerMethod.getMethod().getName();
        return controller.substring(0, 1).toLowerCase(Locale.ROOT) + controller.substring(1)
                + method.substring(0, 1).toUpperCase(Locale.ROOT) + method.substring(1);
    }

    private static ListDefinition definition(ListQuery listQuery) {
        try {
            Field field = listQuery.definedBy().getDeclaredField(ListQuery.DEFINITION_FIELD);
            field.setAccessible(true);
            return (ListDefinition) field.get(null);
        } catch (ReflectiveOperationException | ClassCastException | NullPointerException failure) {
            throw new IllegalStateException("No static ListDefinition " + ListQuery.DEFINITION_FIELD + " in "
                    + listQuery.definedBy().getName(), failure);
        }
    }

    /** The {@code @RequestParam MultiValueMap} argument that receives all query parameters is not one itself. */
    private static void removeRawQueryMap(Operation operation, HandlerMethod handlerMethod) {
        if (operation.getParameters() == null) {
            return;
        }
        for (MethodParameter argument : handlerMethod.getMethodParameters()) {
            argument.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
            if (argument.hasParameterAnnotation(RequestParam.class)
                    && Map.class.isAssignableFrom(argument.getParameterType())) {
                operation.getParameters().removeIf(parameter -> "query".equals(parameter.getIn())
                        && parameter.getName().equals(argument.getParameterName()));
            }
        }
    }

    private static void documentListQuery(Operation operation, ListDefinition definition) {
        List<Parameter> annotated = operation.getParameters() == null ? List.of() : operation.getParameters();
        List<Parameter> parameters = new ArrayList<>();
        parameters.add(new QueryParameter().name("page").required(false)
                .description("0-based page number; a page past the end has no items.")
                .schema(Schemas.integer("int32").minimum(BigDecimal.ZERO)._default(0)));
        parameters.add(new QueryParameter().name("size").required(false).description("Page size.")
                .schema(Schemas.integer("int32").minimum(BigDecimal.ONE)
                        .maximum(BigDecimal.valueOf(ListParameters.MAX_SIZE))
                        ._default(ListParameters.DEFAULT_SIZE)));
        parameters.add(sortParameter(definition));
        for (String filter : new TreeSet<>(definition.filters())) {
            parameters.add(annotated.stream().filter(parameter -> filter.equals(parameter.getName())).findFirst()
                    .orElseGet(() -> new QueryParameter().name(filter).required(false).schema(Schemas.string())));
        }
        for (Parameter parameter : annotated) {
            if (!definition.filters().contains(parameter.getName())) {
                throw new IllegalStateException("Query parameter " + parameter.getName()
                        + " is documented but not part of the list definition of " + operation.getOperationId());
            }
        }
        parameters.forEach(parameter -> parameter.setRequired(false));
        operation.setParameters(parameters);
    }

    private static Parameter sortParameter(ListDefinition definition) {
        List<Object> values = new ArrayList<>();
        for (String field : new TreeSet<>(definition.sortFields())) {
            values.add(field);
            values.add(field + ",asc");
            values.add(field + ",desc");
        }
        SortOrder defaultSort = definition.defaultSort();
        String defaultValue = defaultSort.field() + (defaultSort.descending() ? ",desc" : ",asc");
        Schema<Object> schema = Schemas.string()._default(defaultValue);
        schema.setEnum(values);
        return new QueryParameter().name("sort").required(false).schema(schema)
                .description("One sort field and an optional direction (asc if omitted; the direction is case-"
                        + "insensitive). Ties are broken by the primary key. Default: " + defaultValue + ".");
    }

    private static void documentCreated(Operation operation, ApiCreated created) {
        ApiResponse ok = operation.getResponses().remove("200");
        if (ok == null) {
            throw new IllegalStateException(operation.getOperationId() + " has no 200 response to turn into 201");
        }
        ok.setDescription("Created");
        ok.addHeaderObject("Location", new Header().required(true)
                .description("The URI of the new resource, also on a replay (built from the body).")
                .schema(Schemas.string().format("uri-reference").example(created.location())));
        operation.getResponses().addApiResponse("201", ok);
    }

    private static void documentIdempotencyKey(Operation operation) {
        if (operation.getParameters() == null) {
            return;
        }
        for (Parameter parameter : operation.getParameters()) {
            if ("header".equals(parameter.getIn()) && IdempotencyKey.HEADER.equals(parameter.getName())) {
                parameter.required(true)
                        .description("Required (ApiSpecification.md §1.1): one business effect per key, scoped to the "
                                + "user; the same key with the same body replays the stored response, with another "
                                + "body it is 409 IDEMPOTENCY_KEY_REUSED. A UUID is recommended.")
                        .schema(Schemas.string().minLength(1).maxLength(255).pattern(IDEMPOTENCY_KEY_PATTERN));
                for (Map.Entry<String, ApiResponse> response : operation.getResponses().entrySet()) {
                    if (response.getKey().startsWith("2")) {
                        response.getValue().addHeaderObject(IdempotentResult.REPLAYED_HEADER, new Header()
                                .description("\"true\" when the stored response of an earlier request is replayed.")
                                .schema(Schemas.string().example("true")));
                    }
                }
                ProblemResponses.add(operation, ErrorCode.IDEMPOTENCY_KEY_MISSING,
                        ErrorCode.IDEMPOTENCY_KEY_INVALID,
                        ErrorCode.IDEMPOTENCY_KEY_REUSED);
            }
        }
    }
}
