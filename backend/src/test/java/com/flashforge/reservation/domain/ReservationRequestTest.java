package com.flashforge.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.reservation.domain.ReservationRequest.Line;
import com.flashforge.shared.error.InvalidRequestException;

/** The validation rules of {@code ApiSpecification.md} §4.5 (V-01, V-03 – V-08, C-04) without HTTP. */
class ReservationRequestTest {

    private static final UUID CAMPAIGN = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.randomUUID();
    private static final int MAX_QUANTITY = 5;

    @ParameterizedTest
    @ValueSource(ints = {1, 5})
    void acceptsOneItemWithinTheBounds(int quantity) {
        ReservationRequest request = ReservationRequest.of(CAMPAIGN, List.of(new Line(PRODUCT, quantity)), MAX_QUANTITY);

        assertThat(request).isEqualTo(new ReservationRequest(CAMPAIGN, PRODUCT, quantity));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 6})
    void rejectsAQuantityOutsideTheBounds(int quantity) {
        assertInvalid(CAMPAIGN, List.of(new Line(PRODUCT, quantity)));
    }

    @Test
    void theUpperBoundComesFromTheConfiguration() {
        assertThat(ReservationRequest.of(CAMPAIGN, List.of(new Line(PRODUCT, 7)), 7).quantity()).isEqualTo(7);
        assertThatThrownBy(() -> ReservationRequest.of(CAMPAIGN, List.of(new Line(PRODUCT, 2)), 1))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void rejectsMissingOrEmptyItems() {
        assertInvalid(CAMPAIGN, null);
        assertInvalid(CAMPAIGN, List.of());
        List<Line> nullItem = new ArrayList<>();
        nullItem.add(null);
        assertInvalid(CAMPAIGN, nullItem);
    }

    /** MVP: exactly one product, and two lines of the same product are not merged. */
    @Test
    void rejectsMoreThanOneItem() {
        assertInvalid(CAMPAIGN, List.of(new Line(PRODUCT, 1), new Line(UUID.randomUUID(), 1)));
        assertInvalid(CAMPAIGN, List.of(new Line(PRODUCT, 1), new Line(PRODUCT, 1)));
    }

    @Test
    void rejectsMissingFields() {
        assertInvalid(null, List.of(new Line(PRODUCT, 1)));
        assertInvalid(CAMPAIGN, List.of(new Line(null, 1)));
        assertInvalid(CAMPAIGN, List.of(new Line(PRODUCT, null)));
    }

    @Test
    void theCanonicalFormDependsOnlyOnTheContent() {
        ReservationRequest request = new ReservationRequest(CAMPAIGN, PRODUCT, 2);

        assertThat(request.canonicalForm()).isEqualTo("{\"campaignId\":\"" + CAMPAIGN
                + "\",\"items\":[{\"productId\":\"" + PRODUCT + "\",\"quantity\":2}]}");
        assertThat(new ReservationRequest(CAMPAIGN, PRODUCT, 3).canonicalForm())
                .isNotEqualTo(request.canonicalForm());
    }

    private static void assertInvalid(UUID campaignId, List<Line> items) {
        assertThatThrownBy(() -> ReservationRequest.of(campaignId, items, MAX_QUANTITY))
                .isInstanceOf(InvalidRequestException.class);
    }
}
