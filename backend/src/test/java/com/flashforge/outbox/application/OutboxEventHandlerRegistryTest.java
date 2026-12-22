package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.flashforge.outbox.domain.OutboxEventType;

/**
 * Which events the dispatcher may claim (OUT-003): types without a catalog handler always; a type with one only
 * when it is registered. Until PAY-002, {@code OrderCreated} waits.
 */
class OutboxEventHandlerRegistryTest {

    @Test
    void withoutHandlersEveryTypeButOrderCreatedIsDispatchable() {
        OutboxEventHandlerRegistry registry = new OutboxEventHandlerRegistry(List.of());

        assertThat(registry.dispatchableTypes()).isEqualTo(EnumSet.complementOf(EnumSet.of(OutboxEventType.ORDER_CREATED)));
        assertThat(registry.waitingTypes()).containsExactly(OutboxEventType.ORDER_CREATED);
        assertThat(registry.handlerFor(OutboxEventType.RESERVATION_CREATED)).isEmpty();
    }

    /** Only OrderCreated has a handler in the catalog (Architecture.md §6.9, column "İşleyen (MVP)"). */
    @Test
    void onlyOrderCreatedRequiresAHandler() {
        for (OutboxEventType type : OutboxEventType.values()) {
            assertThat(type.handlerRequired()).as(type.eventName()).isEqualTo(type == OutboxEventType.ORDER_CREATED);
            assertThat(OutboxEventType.ofEventName(type.eventName())).isEqualTo(type);
        }
        assertThatThrownBy(() -> OutboxEventType.ofEventName("Unknown")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRegisteredHandlerMakesItsTypeDispatchable() {
        OutboxEventHandler orderCreated = handler(OutboxEventType.ORDER_CREATED);
        OutboxEventHandlerRegistry registry = new OutboxEventHandlerRegistry(List.of(orderCreated));

        assertThat(registry.dispatchableTypes()).isEqualTo(EnumSet.allOf(OutboxEventType.class));
        assertThat(registry.waitingTypes()).isEmpty();
        assertThat(registry.handlerFor(OutboxEventType.ORDER_CREATED)).containsSame(orderCreated);
    }

    @Test
    void twoHandlersForOneTypeAreRejected() {
        assertThatThrownBy(() -> new OutboxEventHandlerRegistry(
                List.of(handler(OutboxEventType.ORDER_CREATED), handler(OutboxEventType.ORDER_CREATED))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Two outbox handlers for OrderCreated");
    }

    static OutboxEventHandler handler(OutboxEventType type) {
        return new OutboxEventHandler() {
            @Override
            public OutboxEventType eventType() {
                return type;
            }

            @Override
            public void handle(ClaimedOutboxEvent event) {
            }
        };
    }
}
