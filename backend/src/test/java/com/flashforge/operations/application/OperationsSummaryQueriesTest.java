package com.flashforge.operations.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.flashforge.operations.application.StatusCounts.Subject;

/** A missing or doubled count stops the application at the start instead of showing a wrong overview. */
class OperationsSummaryQueriesTest {

    @Test
    void everySubjectNeedsItsCounts() {
        List<StatusCounts> withoutEvents = counts().filter(count -> count.subject() != Subject.EVENTS).toList();

        assertThatThrownBy(() -> new OperationsSummaryQueries(withoutEvents, now -> 0, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("EVENTS");
    }

    @Test
    void aSubjectIsCountedOnlyOnce() {
        List<StatusCounts> twice = Stream.concat(counts(), Stream.of(new NoCounts(Subject.ORDERS))).toList();

        assertThatThrownBy(() -> new OperationsSummaryQueries(twice, now -> 0, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ORDERS");
    }

    private static Stream<StatusCounts> counts() {
        return Arrays.stream(Subject.values()).map(NoCounts::new);
    }

    private record NoCounts(Subject subject) implements StatusCounts {

        @Override
        public Map<Subject, Long> countByStatus(Instant now) {
            return Map.of();
        }
    }
}
