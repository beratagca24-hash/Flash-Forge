package com.flashforge.shared.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.shared.error.InvalidRequestException;

/** The allowlist and pagination rules of {@code ApiSpecification.md} §6 (OPS-001) without HTTP. */
class ListParametersTest {

    private enum Colour {
        RED, GREEN
    }

    private static final ListDefinition DEFINITION = new ListDefinition(Set.of("status", "ownerId", "from", "to"),
            Set.of("createdAt", "name"), SortOrder.descending("createdAt"));

    @Test
    void appliesTheDefaultsWithoutParameters() {
        ListParameters parameters = parse(Map.of());

        assertThat(parameters.page()).isZero();
        assertThat(parameters.size()).isEqualTo(20);
        assertThat(parameters.offset()).isZero();
        assertThat(parameters.sort()).isEqualTo(SortOrder.descending("createdAt"));
        assertThat(parameters.uuid("ownerId")).isEmpty();
        assertThat(parameters.enumValue("status", Colour.class)).isEmpty();
    }

    @Test
    void readsPageSizeAndSort() {
        ListParameters parameters = parse(query("page", "3", "size", "100", "sort", "name,DESC"));

        assertThat(parameters.page()).isEqualTo(3);
        assertThat(parameters.size()).isEqualTo(100);
        assertThat(parameters.offset()).isEqualTo(300);
        assertThat(parameters.sort()).isEqualTo(SortOrder.descending("name"));
    }

    @Test
    void aSortWithoutDirectionIsAscending() {
        assertThat(parse(query("sort", "name")).sort()).isEqualTo(SortOrder.ascending("name"));
        assertThat(parse(query("sort", "createdAt,asc")).sort()).isEqualTo(SortOrder.ascending("createdAt"));
    }

    @Test
    void theOffsetOfTheLastPossiblePageDoesNotOverflow() {
        ListParameters parameters = parse(query("page", String.valueOf(Integer.MAX_VALUE), "size", "100"));

        assertThat(parameters.offset()).isEqualTo(Integer.MAX_VALUE * 100L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "page=x", "page=1.5", "page=99999999999", "size=0", "size=101", "size=-5",
            "size=ten", "sort=unknown", "sort=created_at", "sort=name,up", "sort=name,asc,desc", "sort=,asc",
            "sort=name;DROP TABLE users", "status=", "status=%20", "colour=RED", "PAGE=1", "overdue=true"})
    void rejectsAParameterOutsideTheRules(String parameter) {
        String[] parts = parameter.split("=", 2);
        String value = parts[1].replace("%20", " ");

        assertThatThrownBy(() -> parse(query(parts[0], value))).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void rejectsARepeatedParameter() {
        Map<String, List<String>> query = Map.of("status", List.of("RED", "GREEN"));

        assertThatThrownBy(() -> parse(query)).isInstanceOf(InvalidRequestException.class)
                .hasMessage("status must be given once");
    }

    @Test
    void anUnknownParameterIsNotEchoedBack() {
        assertThatThrownBy(() -> parse(query("<script>", "x"))).isInstanceOf(InvalidRequestException.class)
                .hasMessage("Unknown query parameter; allowed: [from, ownerId, page, size, sort, status, to]");
    }

    @Test
    void readsTypedFilters() {
        UUID owner = UUID.randomUUID();
        ListParameters parameters = parse(query("ownerId", owner.toString(), "status", "GREEN", "from",
                "2026-12-23T09:00:00Z", "to", "2026-12-23T12:00:00+03:00"));

        assertThat(parameters.uuid("ownerId")).contains(owner);
        assertThat(parameters.enumValue("status", Colour.class)).contains(Colour.GREEN);
        assertThat(parameters.timeRange("from", "to")).isEqualTo(new ListParameters.TimeRange(
                Instant.parse("2026-12-23T09:00:00Z"), Instant.parse("2026-12-23T09:00:00Z")));
    }

    @Test
    void anOpenTimeRangeHasNullBounds() {
        assertThat(parse(query("from", "2026-12-23T09:00:00Z")).timeRange("from", "to"))
                .isEqualTo(new ListParameters.TimeRange(Instant.parse("2026-12-23T09:00:00Z"), null));
    }

    @Test
    void rejectsFilterValuesOfTheWrongType() {
        assertThatThrownBy(() -> parse(query("ownerId", "42")).uuid("ownerId"))
                .isInstanceOf(InvalidRequestException.class).hasMessage("ownerId must be a UUID");
        assertThatThrownBy(() -> parse(query("status", "red")).enumValue("status", Colour.class))
                .isInstanceOf(InvalidRequestException.class).hasMessage("status must be one of [GREEN, RED]");
        assertThatThrownBy(() -> parse(query("from", "2026-12-23")).timeRange("from", "to"))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> parse(query("from", "2026-12-23T10:00:00Z", "to", "2026-12-23T09:00:00Z"))
                .timeRange("from", "to"))
                .isInstanceOf(InvalidRequestException.class).hasMessage("from must not be after to");
    }

    @Test
    void readsAValueFromAnAllowlist() {
        assertThat(parse(query("status", "Open")).oneOf("status", Set.of("Open", "Closed"))).contains("Open");
        assertThat(parse(Map.of()).oneOf("status", Set.of("Open"))).isEmpty();
        assertThatThrownBy(() -> parse(query("status", "open")).oneOf("status", Set.of("Open", "Closed")))
                .isInstanceOf(InvalidRequestException.class).hasMessage("status must be one of [Closed, Open]");
    }

    @Test
    void readsFreeTextUpToItsMaximumLength() {
        assertThat(parse(query("status", "  red shoes ")).text("status", 9)).contains("red shoes");
        assertThat(parse(Map.of()).text("status", 9)).isEmpty();
        assertThatThrownBy(() -> parse(query("status", "0123456789")).text("status", 9))
                .isInstanceOf(InvalidRequestException.class).hasMessage("status must be at most 9 characters");
    }

    @Test
    void readingAFilterOutsideTheDefinitionIsAProgrammingError() {
        assertThatThrownBy(() -> parse(Map.of()).uuid("customerId")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDefinitionNeedsAnAllowedDefaultSortAndNoReservedFilterNames() {
        assertThatThrownBy(() -> new ListDefinition(Set.of(), Set.of("name"), SortOrder.ascending("createdAt")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ListDefinition(Set.of("page"), Set.of("name"), SortOrder.ascending("name")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPageKnowsItsTotalPages() {
        ListParameters parameters = parse(query("size", "2", "page", "1"));

        assertThat(PageView.of(List.of("c"), parameters, 3)).isEqualTo(new PageView<>(List.of("c"), 1, 2, 3, 2));
        assertThat(PageView.of(List.of(), parameters, 0)).isEqualTo(new PageView<>(List.of(), 1, 2, 0, 0));
        assertThat(PageView.of(List.of(), parameters, 4).totalPages()).isEqualTo(2);
    }

    private static ListParameters parse(Map<String, List<String>> query) {
        return ListParameters.parse(query, DEFINITION);
    }

    private static Map<String, List<String>> query(String... namesAndValues) {
        Map<String, List<String>> query = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            query.put(namesAndValues[i], Arrays.asList(namesAndValues[i + 1]));
        }
        return query;
    }
}
