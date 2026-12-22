package com.flashforge.reservation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;

import com.flashforge.campaign.application.CustomerCampaignQuotas;
import com.flashforge.inventory.application.InventoryService;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.reservation.domain.ReservationExpiredException;
import com.flashforge.reservation.domain.ReservationNotActiveException;
import com.flashforge.reservation.domain.ReservationNotFoundException;
import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.reservation.infrastructure.ReservationRepository;
import com.flashforge.reservation.infrastructure.ReservationRepository.HeldItem;
import com.flashforge.reservation.infrastructure.ReservationRepository.StoredItem;

/**
 * How T2's reservation part reports a refused transition ({@code ApiSpecification.md} §4.7): unknown or someone
 * else's → not found (no transition attempted); not {@code ACTIVE} → not active, checked before the expiry; an
 * {@code ACTIVE} row the guard refused → expired. The SQL itself runs against PostgreSQL in {@code OrderIT} and
 * {@code OrderLockWaitIT}.
 */
class ReservationTransitionsTest {

    private static final UUID RESERVATION = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID CUSTOMER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID PRODUCT = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID CAMPAIGN = UUID.fromString("00000000-0000-4000-8000-000000000004");
    private static final HeldItem HELD = new HeldItem(CUSTOMER, CAMPAIGN, PRODUCT, 2);

    private ReservationRepository reservations;
    private CustomerCampaignQuotas quotas;
    private InventoryService inventory;
    private OutboxWriter outbox;
    private ReservationTransitions transitions;

    @BeforeEach
    void setUp() {
        reservations = mock(ReservationRepository.class);
        quotas = mock(CustomerCampaignQuotas.class);
        inventory = mock(InventoryService.class);
        outbox = mock(OutboxWriter.class);
        transitions = new ReservationTransitions(reservations, quotas, inventory, outbox);
    }

    @Test
    void anActiveReservationWithinItsTimeIsHandedToTheOrder() {
        when(reservations.lockOwned(RESERVATION, CUSTOMER)).thenReturn(Optional.of(ReservationStatus.ACTIVE));
        when(reservations.markPaymentPending(RESERVATION))
                .thenReturn(Optional.of(new StoredItem(PRODUCT, 2, new BigDecimal("149.90"), "TRY")));

        assertThat(transitions.startPayment(RESERVATION, CUSTOMER))
                .isEqualTo(new ReservedItem(PRODUCT, 2, new BigDecimal("149.90"), "TRY"));
        verifyNoInteractions(quotas, inventory, outbox);
    }

    @Test
    void anUnknownOrForeignReservationIsNotFoundAndNotTransitioned() {
        when(reservations.lockOwned(RESERVATION, CUSTOMER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> transitions.startPayment(RESERVATION, CUSTOMER))
                .isInstanceOf(ReservationNotFoundException.class);
        verify(reservations, never()).markPaymentPending(RESERVATION);
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void aReservationThatIsNotActiveIsReportedAsSuchEvenIfItsTimeRanOut(ReservationStatus status) {
        when(reservations.lockOwned(RESERVATION, CUSTOMER)).thenReturn(Optional.of(status));
        when(reservations.markPaymentPending(RESERVATION)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> transitions.startPayment(RESERVATION, CUSTOMER))
                .isInstanceOf(ReservationNotActiveException.class)
                .hasMessageContaining(RESERVATION.toString());
        verifyNoInteractions(quotas, inventory, outbox);
    }

    @Test
    void anActiveReservationTheGuardRefusedHasExpired() {
        when(reservations.lockOwned(RESERVATION, CUSTOMER)).thenReturn(Optional.of(ReservationStatus.ACTIVE));
        when(reservations.markPaymentPending(RESERVATION)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> transitions.startPayment(RESERVATION, CUSTOMER))
                .isInstanceOf(ReservationExpiredException.class);
        verifyNoInteractions(quotas, inventory, outbox);
    }
    /**
     * T4's reservation part (PAY-002): PAYMENT_PENDING → CONFIRMED, then the held stock is sold. The quota is left
     * alone: a purchase keeps counting against the per-customer limit (CAM-003, Q-03).
     */
    @Test
    void aConfirmedSaleSellsTheHeldStockAndKeepsTheQuota() {
        when(reservations.markAfterPayment(RESERVATION, ReservationStatus.CONFIRMED,
                List.of(ReservationStatus.PAYMENT_PENDING))).thenReturn(Optional.of(HELD));

        transitions.confirmSale(RESERVATION);

        verify(inventory).sell(PRODUCT, 2);
        verify(inventory, never()).release(PRODUCT, 2);
        verifyNoInteractions(quotas, outbox);
    }

    /**
     * T5/T7's reservation part: PAYMENT_PENDING → RELEASED, then the owner's quota and the held stock are given
     * back (CAM-003, Q-02), in the lock order of Architecture.md §8; the stock is released, not sold.
     */
    @Test
    void aReleaseAfterPaymentGivesTheQuotaAndTheHeldStockBack() {
        when(reservations.markAfterPayment(RESERVATION, ReservationStatus.RELEASED,
                List.of(ReservationStatus.PAYMENT_PENDING))).thenReturn(Optional.of(HELD));

        transitions.releaseAfterPayment(RESERVATION);

        InOrder order = inOrder(quotas, inventory);
        order.verify(quotas).release(CAMPAIGN, PRODUCT, CUSTOMER, 2);
        order.verify(inventory).release(PRODUCT, 2);
        verify(inventory, never()).sell(PRODUCT, 2);
        verifyNoInteractions(outbox);
    }

    /** T3: ACTIVE → EXPIRED, then the owner's quota and the stock are given back and the event is written. */
    @Test
    void anExpiryGivesTheQuotaAndTheHeldStockBack() {
        when(reservations.markExpired(RESERVATION)).thenReturn(Optional.of(HELD));

        assertThat(transitions.expire(RESERVATION)).isTrue();

        InOrder order = inOrder(quotas, inventory, outbox);
        order.verify(quotas).release(CAMPAIGN, PRODUCT, CUSTOMER, 2);
        order.verify(inventory).release(PRODUCT, 2);
        order.verify(outbox).append(eq(OutboxEventType.RESERVATION_EXPIRED), eq(RESERVATION), any());
    }

    /** A refused T3 guard writes nothing: no quota, no stock, no event (§6.0, implementation rule 2). */
    @Test
    void aRefusedExpiryReleasesNothing() {
        when(reservations.markExpired(RESERVATION)).thenReturn(Optional.empty());

        assertThat(transitions.expire(RESERVATION)).isFalse();

        verifyNoInteractions(quotas, inventory, outbox);
    }

    /** Rule 3: a quota that does not cover the reservation stops the release before the stock changes. */
    @Test
    void aQuotaThatDoesNotCoverTheReservationStopsTheRelease() {
        when(reservations.markExpired(RESERVATION)).thenReturn(Optional.of(HELD));
        doThrow(new IllegalStateException("no quota row")).when(quotas).release(CAMPAIGN, PRODUCT, CUSTOMER, 2);

        assertThatThrownBy(() -> transitions.expire(RESERVATION)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(inventory, outbox);
    }

    /**
     * Architecture.md §6.0 rule 3: the attempt and order gates already changed their rows, so a reservation that is
     * not PAYMENT_PENDING is an invariant breach — the caller's transaction must roll back, the stock untouched.
     */
    @Test
    void aPaymentOutcomeOnAReservationThatIsNotPaymentPendingFails() {
        when(reservations.markAfterPayment(eq(RESERVATION), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> transitions.confirmSale(RESERVATION)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(RESERVATION.toString());
        assertThatThrownBy(() -> transitions.releaseAfterPayment(RESERVATION))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(quotas, inventory, outbox);
    }
}
