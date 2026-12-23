package com.flashforge.shared.query;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The {@code WHERE} and {@code ORDER BY} clauses of an admin list query, built only from SQL fragments written in
 * code: a condition is a constant such as {@code "r.status = :status"} and its value is bound as a parameter, and a
 * sort field is mapped to a column through the repository's own allowlist. Client input never becomes SQL text
 * (ProjectRules §3).
 */
public final class SqlConditions {

    private final List<String> conditions = new ArrayList<>();
    private final Map<String, Object> parameters = new LinkedHashMap<>();

    /**
     * Adds a condition with one named parameter.
     *
     * @param condition a constant SQL fragment from code that references {@code :parameter}
     * @param value bound as the parameter; an {@link Instant} is bound as a UTC {@code timestamptz}, an enum by name
     */
    public SqlConditions add(String condition, String parameter, Object value) {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(parameter, "parameter");
        Objects.requireNonNull(value, "value");
        if (parameters.containsKey(parameter)) {
            throw new IllegalArgumentException("Parameter " + parameter + " is already bound");
        }
        conditions.add(condition);
        parameters.put(parameter, bindable(value));
        return this;
    }

    /** {@code ""} without conditions, otherwise {@code " WHERE a AND b"}. */
    public String where() {
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    public Map<String, Object> parameters() {
        return Collections.unmodifiableMap(parameters);
    }

    /**
     * {@code " ORDER BY <column> ASC|DESC, <uniqueColumn> ASC"}. The unique column breaks ties, so pages never
     * overlap or skip rows while the data does not change.
     *
     * @param columns the repository's allowlist: API sort field → SQL column
     * @throws IllegalArgumentException if the sort field is not in {@code columns} (a programming error: the field
     *     was validated against the list definition)
     */
    public static String orderBy(SortOrder sort, Map<String, String> columns, String uniqueColumn) {
        String column = columns.get(sort.field());
        if (column == null) {
            throw new IllegalArgumentException("No column for sort field " + sort.field());
        }
        return " ORDER BY " + column + (sort.descending() ? " DESC" : " ASC") + ", " + uniqueColumn + " ASC";
    }

    private static Object bindable(Object value) {
        if (value instanceof Instant instant) {
            return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
        }
        if (value instanceof Enum<?> constant) {
            return constant.name();
        }
        return value;
    }
}
