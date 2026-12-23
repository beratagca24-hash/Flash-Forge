package com.flashforge.shared.query;

import java.util.List;
import java.util.Objects;

/**
 * One page of a list endpoint ({@code ApiSpecification.md} §6): {@code items}, {@code page}, {@code size},
 * {@code totalElements}, {@code totalPages}.
 *
 * @param page 0-based, as requested; a page past the end has no items
 * @param size the requested page size, not the number of items on this page
 */
public record PageView<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public PageView {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
    }

    /** The page of {@code parameters} holding {@code items}, out of {@code totalElements} matching rows. */
    public static <T> PageView<T> of(List<T> items, ListParameters parameters, long totalElements) {
        int size = parameters.size();
        long totalPages = (totalElements + size - 1) / size;
        return new PageView<>(items, parameters.page(), size, totalElements, Math.toIntExact(totalPages));
    }
}
