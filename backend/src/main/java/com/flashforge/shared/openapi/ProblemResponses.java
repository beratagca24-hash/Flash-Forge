package com.flashforge.shared.openapi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.flashforge.shared.error.ErrorCode;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;

/**
 * The error responses of the document: Problem Details (RFC 9457) with {@code code} and {@code correlationId}
 * ({@code ApiSpecification.md} §7). Each error response lists its codes in its description and in
 * {@value #CODES_EXTENSION}.
 */
final class ProblemResponses {

    /** The component name of the error body. */
    static final String PROBLEM_SCHEMA = "Problem";

    /** The machine-readable list of the {@code code}s a response can carry. */
    static final String CODES_EXTENSION = "x-error-codes";

    static final String PROBLEM_MEDIA_TYPE = "application/problem+json";

    private ProblemResponses() {
    }

    /** The shared error body; {@code code} is one of the whole catalog. */
    static Schema<Object> problemSchema() {
        Schema<Object> code = Schemas.string().description("The error code; the catalog is ApiSpecification.md §7.");
        code.setEnum(Arrays.stream(ErrorCode.values()).<Object>map(ErrorCode::name).toList());
        Map<String, Schema> properties = new LinkedHashMap<>();
        properties.put("type", Schemas.string().format("uri")
                .example("https://flashforge.local/problems/insufficient-stock"));
        properties.put("title", Schemas.string().example("Insufficient stock"));
        properties.put("status", Schemas.integer("int32").example(409));
        properties.put("detail", Schemas.string().description("A human-readable explanation; never echoes secrets."));
        properties.put("instance", Schemas.string().format("uri-reference").example("/api/v1/reservations"));
        properties.put("code", code);
        properties.put("correlationId", Schemas.string()
                .description("Also sent as the X-Correlation-ID response header."));
        Schema<Object> problem = Schemas.object()
                .description("RFC 9457 Problem Details with the FlashForge error code and the correlation ID.");
        problem.setProperties(properties);
        problem.setRequired(List.of("type", "title", "status", "code", "correlationId"));
        return problem;
    }

    /**
     * Adds the codes to the operation, each under its own HTTP status, merging with the codes already documented
     * there. A {@code 503 SERVICE_BUSY} response also documents its {@code Retry-After} header.
     */
    static void add(Operation operation, ErrorCode... codes) {
        if (operation.getResponses() == null) {
            operation.setResponses(new ApiResponses());
        }
        Map<Integer, List<ErrorCode>> byStatus = Arrays.stream(codes)
                .collect(Collectors.groupingBy(ErrorCode::status, LinkedHashMap::new, Collectors.toList()));
        byStatus.forEach((status, newCodes) -> merge(operation.getResponses(), String.valueOf(status), newCodes));
    }

    @SuppressWarnings("unchecked")
    private static void merge(ApiResponses responses, String status, List<ErrorCode> newCodes) {
        ApiResponse response = responses.get(status);
        List<String> codes = new ArrayList<>();
        if (response != null && response.getExtensions() != null
                && response.getExtensions().get(CODES_EXTENSION) instanceof List<?> existing) {
            codes.addAll((List<String>) existing);
        }
        for (ErrorCode code : newCodes) {
            if (!codes.contains(code.name())) {
                codes.add(code.name());
            }
        }
        ApiResponse merged = new ApiResponse()
                .description("Problem Details; code: " + String.join(", ", codes))
                .content(new Content().addMediaType(PROBLEM_MEDIA_TYPE,
                        new MediaType().schema(Schemas.ref(PROBLEM_SCHEMA))));
        merged.addExtension(CODES_EXTENSION, codes);
        if (codes.contains(ErrorCode.SERVICE_BUSY.name())) {
            merged.addHeaderObject("Retry-After", new Header()
                    .description("Seconds to wait before retrying; retrying with the same Idempotency-Key is safe.")
                    .schema(Schemas.integer("int32").example(1)));
        }
        responses.addApiResponse(status, merged);
    }
}
