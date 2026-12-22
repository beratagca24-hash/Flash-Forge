package com.flashforge.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.order.infrastructure.OrderRepository;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.payment.application.PaymentAttempts;
import com.flashforge.reservation.application.ReservationTransitions;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.error.InvalidRequestException;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentCommandExecutor;

/** The parts of order creation that run before the transaction: validation and the canonical request. */
class OrderCreationTest {

    @Test
    void aMissingReservationIdIsRefusedBeforeAnythingElse() {
        IdempotentCommandExecutor executor = mock(IdempotentCommandExecutor.class);
        CurrentUser currentUser = mock(CurrentUser.class);
        OrderCreation creation = new OrderCreation(executor, currentUser, mock(ReservationTransitions.class),
                mock(OrderRepository.class), mock(PaymentAttempts.class), mock(OutboxWriter.class));

        assertThatThrownBy(() -> creation.create(IdempotencyKey.parse("key"), null))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(executor, currentUser);
    }

    /** The idempotency hash depends on the reservation ID only, in one fixed form. */
    @Test
    void theCanonicalRequestIsTheReservationId() {
        UUID reservationId = UUID.fromString("b71e77c9-9427-44b9-962f-fc2cded23f11");

        assertThat(OrderCreation.canonicalForm(reservationId))
                .isEqualTo("{\"reservationId\":\"b71e77c9-9427-44b9-962f-fc2cded23f11\"}");
    }
}
