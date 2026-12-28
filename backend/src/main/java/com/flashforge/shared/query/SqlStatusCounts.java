package com.flashforge.shared.query;

import java.util.EnumMap;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;

/** The number of rows per {@code status} of one table, for the operations summary. */
public final class SqlStatusCounts {

    private SqlStatusCounts() {
    }

    /**
     * One query, without locks, in the caller's transaction.
     *
     * @param table a table name written in code, never client input
     * @return every constant of {@code type} in its order, also those without a row (0)
     */
    public static <E extends Enum<E>> Map<E, Long> of(JdbcClient jdbcClient, String table, Class<E> type) {
        return withZeros(type, jdbcClient.sql("SELECT status, count(*) AS total FROM " + table + " GROUP BY status")
                .query((rs, rowNum) -> Map.entry(Enum.valueOf(type, rs.getString("status")), rs.getLong("total")))
                .list());
    }

    /** The counts as a map that also has the constants nobody counted. */
    public static <E extends Enum<E>> Map<E, Long> withZeros(Class<E> type, Iterable<Map.Entry<E, Long>> counts) {
        Map<E, Long> all = new EnumMap<>(type);
        for (E constant : type.getEnumConstants()) {
            all.put(constant, 0L);
        }
        counts.forEach(count -> all.put(count.getKey(), count.getValue()));
        return all;
    }
}
