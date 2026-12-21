package com.flashforge.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class ErrorCodeTest {

    private static final Pattern CATALOG_ROW = Pattern.compile("^\\| `([A-Z_]+)` \\| (\\d{3}) \\|");

    @Test
    void matchesTheCatalogInTheApiSpecification() throws IOException {
        Map<String, Integer> documented = Files.readAllLines(Path.of("../documents/ApiSpecification.md")).stream()
                .map(CATALOG_ROW::matcher)
                .filter(matcher -> matcher.find())
                .collect(Collectors.toMap(m -> m.group(1), m -> Integer.parseInt(m.group(2))));

        Map<String, Integer> defined = Arrays.stream(ErrorCode.values())
                .collect(Collectors.toMap(Enum::name, ErrorCode::status));

        assertThat(defined).isEqualTo(documented);
    }

    @Test
    void derivesTypeAndTitleFromTheCode() {
        assertThat(ErrorCode.INSUFFICIENT_STOCK.type())
                .hasToString("https://flashforge.local/problems/insufficient-stock");
        assertThat(ErrorCode.INSUFFICIENT_STOCK.title()).isEqualTo("Insufficient stock");
    }
}
