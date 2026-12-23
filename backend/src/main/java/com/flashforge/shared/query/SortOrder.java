package com.flashforge.shared.query;

import java.util.Objects;

/**
 * The order of a list: one allowlisted API field name and its direction ({@code sort=createdAt,desc}).
 *
 * @param field an API field name from the endpoint's allowlist, never a column name
 */
public record SortOrder(String field, boolean descending) {

    public SortOrder {
        Objects.requireNonNull(field, "field");
    }

    public static SortOrder ascending(String field) {
        return new SortOrder(field, false);
    }

    public static SortOrder descending(String field) {
        return new SortOrder(field, true);
    }
}
