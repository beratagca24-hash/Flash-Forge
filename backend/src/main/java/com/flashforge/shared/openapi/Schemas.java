package com.flashforge.shared.openapi;

import java.util.Set;

import io.swagger.v3.oas.models.media.Schema;

/**
 * Schemas built in code. The document is OpenAPI 3.1, which reads the JSON Schema {@code type} from
 * {@link Schema#getTypes()}; both fields are set so that the schema is also right in 3.0.
 */
final class Schemas {

    private Schemas() {
    }

    static Schema<Object> typed(String type) {
        Schema<Object> schema = new Schema<>();
        schema.type(type);
        schema.types(Set.of(type));
        return schema;
    }

    static Schema<Object> string() {
        return typed("string");
    }

    static Schema<Object> integer(String format) {
        return typed("integer").format(format);
    }

    static Schema<Object> object() {
        return typed("object");
    }

    static Schema<Object> ref(String schemaName) {
        return new Schema<>().$ref("#/components/schemas/" + schemaName);
    }
}
