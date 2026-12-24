package com.flashforge.shared.query;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.flashforge.shared.error.InvalidRequestException;

/**
 * The validated query parameters of a list request ({@code ApiSpecification.md} §6): {@code page} (0-based, default
 * 0), {@code size} (1–{@value #MAX_SIZE}, default {@value #DEFAULT_SIZE}), {@code sort} ({@code field} or
 * {@code field,asc|desc}) and the endpoint's filters, each given at most once.
 *
 * <p>The parameters are an allowlist: an unknown name, a sort field outside the list, a repeated or empty value or
 * a value of the wrong type is {@code 400 VALIDATION_FAILED}, so a filter the client believes it applied is never
 * silently ignored. Error messages name the allowed values, never echo the client's input.
 */
public final class ListParameters {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    static final String PAGE = "page";
    static final String SIZE = "size";
    static final String SORT = "sort";
    static final Set<String> RESERVED_NAMES = Set.of(PAGE, SIZE, SORT);

    private final ListDefinition definition;
    private final int page;
    private final int size;
    private final SortOrder sort;
    private final Map<String, String> filters;

    private ListParameters(ListDefinition definition, int page, int size, SortOrder sort, Map<String, String> filters) {
        this.definition = definition;
        this.page = page;
        this.size = size;
        this.sort = sort;
        this.filters = filters;
    }

    /**
     * @param query every query parameter of the request with all its values, as the servlet API gives them
     * @throws InvalidRequestException if a parameter breaks a rule
     */
    public static ListParameters parse(Map<String, List<String>> query, ListDefinition definition) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(definition, "definition");
        Map<String, String> values = new HashMap<>();
        for (Map.Entry<String, List<String>> parameter : query.entrySet()) {
            String name = parameter.getKey();
            if (!RESERVED_NAMES.contains(name) && !definition.filters().contains(name)) {
                throw new InvalidRequestException("Unknown query parameter; allowed: " + allowedNames(definition));
            }
            List<String> given = parameter.getValue();
            if (given == null || given.size() != 1) {
                throw new InvalidRequestException(name + " must be given once");
            }
            String value = given.getFirst();
            if (value == null || value.isBlank()) {
                throw new InvalidRequestException(name + " must not be empty");
            }
            values.put(name, value.strip());
        }
        int page = integer(values.remove(PAGE), PAGE, 0, Integer.MAX_VALUE, 0);
        int size = integer(values.remove(SIZE), SIZE, 1, MAX_SIZE, DEFAULT_SIZE);
        SortOrder sort = sort(values.remove(SORT), definition);
        return new ListParameters(definition, page, size, sort, Map.copyOf(values));
    }

    public int page() {
        return page;
    }

    public int size() {
        return size;
    }

    /** The first row of the page: {@code page × size}. */
    public long offset() {
        return (long) page * size;
    }

    public SortOrder sort() {
        return sort;
    }

    /** @throws InvalidRequestException if the filter is present but not a UUID */
    public Optional<UUID> uuid(String filter) {
        return value(filter).map(value -> {
            try {
                return UUID.fromString(value);
            } catch (IllegalArgumentException invalid) {
                throw new InvalidRequestException(filter + " must be a UUID");
            }
        });
    }

    /** An ISO-8601 instant such as {@code 2026-12-23T09:00:00Z}. @throws InvalidRequestException if it is not one */
    public Optional<Instant> instant(String filter) {
        return value(filter).map(value -> {
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException invalid) {
                throw new InvalidRequestException(filter + " must be an ISO-8601 instant, e.g. 2026-12-23T09:00:00Z");
            }
        });
    }

    /**
     * Free text with the surrounding whitespace removed, at most {@code maxLength} characters (an empty value was
     * already refused). @throws InvalidRequestException if it is longer
     */
    public Optional<String> text(String filter, int maxLength) {
        return value(filter).map(value -> {
            if (value.length() > maxLength) {
                throw new InvalidRequestException(filter + " must be at most " + maxLength + " characters");
            }
            return value;
        });
    }

    /** One of the enum's constant names, case-sensitive. @throws InvalidRequestException if it is none of them */
    public <E extends Enum<E>> Optional<E> enumValue(String filter, Class<E> type) {
        return value(filter).map(value -> {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(value)) {
                    return constant;
                }
            }
            Set<String> names = new TreeSet<>();
            for (E constant : type.getEnumConstants()) {
                names.add(constant.name());
            }
            throw new InvalidRequestException(filter + " must be one of " + names);
        });
    }

    /** One of {@code allowed}, case-sensitive. @throws InvalidRequestException if it is none of them */
    public Optional<String> oneOf(String filter, Set<String> allowed) {
        return value(filter).map(value -> {
            if (!allowed.contains(value)) {
                throw new InvalidRequestException(filter + " must be one of " + new TreeSet<>(allowed));
            }
            return value;
        });
    }

    /**
     * A half-open time range {@code [from, to)} of two instant filters.
     *
     * @throws InvalidRequestException if a bound is not an instant or {@code from} is after {@code to}
     */
    public TimeRange timeRange(String fromFilter, String toFilter) {
        Optional<Instant> from = instant(fromFilter);
        Optional<Instant> to = instant(toFilter);
        if (from.isPresent() && to.isPresent() && from.get().isAfter(to.get())) {
            throw new InvalidRequestException(fromFilter + " must not be after " + toFilter);
        }
        return new TimeRange(from.orElse(null), to.orElse(null));
    }

    private Optional<String> value(String filter) {
        if (!definition.filters().contains(filter)) {
            throw new IllegalArgumentException("Filter " + filter + " is not part of the list definition");
        }
        return Optional.ofNullable(filters.get(filter));
    }

    private static int integer(String value, String name, int min, int max, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            throw new InvalidRequestException(name + " must be an integer between " + min + " and " + max);
        }
        if (parsed < min || parsed > max) {
            throw new InvalidRequestException(name + " must be an integer between " + min + " and " + max);
        }
        return parsed;
    }

    private static SortOrder sort(String value, ListDefinition definition) {
        if (value == null) {
            return definition.defaultSort();
        }
        String[] parts = value.split(",", -1);
        String message = "sort must be field or field,asc|desc with field one of " + new TreeSet<>(definition.sortFields());
        if (parts.length > 2 || !definition.sortFields().contains(parts[0].strip())) {
            throw new InvalidRequestException(message);
        }
        String field = parts[0].strip();
        if (parts.length == 1) {
            return SortOrder.ascending(field);
        }
        return switch (parts[1].strip().toLowerCase(Locale.ROOT)) {
            case "asc" -> SortOrder.ascending(field);
            case "desc" -> SortOrder.descending(field);
            default -> throw new InvalidRequestException(message);
        };
    }

    private static Set<String> allowedNames(ListDefinition definition) {
        Set<String> names = new TreeSet<>(RESERVED_NAMES);
        names.addAll(definition.filters());
        return names;
    }

    /** A half-open range {@code [from, to)}; a {@code null} bound is open. */
    public record TimeRange(Instant from, Instant to) {
    }
}
