package com.flashforge.shared.query;

import java.util.Objects;
import java.util.Set;

/**
 * What one list endpoint accepts besides {@code page}, {@code size} and {@code sort}: the filter names, the sort
 * fields and the default order. Anything else is rejected ({@code 400 VALIDATION_FAILED}).
 *
 * @param filters query parameter names of the filters
 * @param sortFields API field names a client may sort by
 * @param defaultSort the order when the request has no {@code sort}; its field must be one of {@code sortFields}
 */
public record ListDefinition(Set<String> filters, Set<String> sortFields, SortOrder defaultSort) {

    public ListDefinition {
        filters = Set.copyOf(Objects.requireNonNull(filters, "filters"));
        sortFields = Set.copyOf(Objects.requireNonNull(sortFields, "sortFields"));
        Objects.requireNonNull(defaultSort, "defaultSort");
        if (!sortFields.contains(defaultSort.field())) {
            throw new IllegalArgumentException("The default sort field " + defaultSort.field() + " is not allowed");
        }
        for (String filter : filters) {
            if (ListParameters.RESERVED_NAMES.contains(filter)) {
                throw new IllegalArgumentException("Filter name " + filter + " is reserved");
            }
        }
    }
}
