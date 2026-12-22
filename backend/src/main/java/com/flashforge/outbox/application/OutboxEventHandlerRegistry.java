package com.flashforge.outbox.application;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.flashforge.outbox.domain.OutboxEventType;

/**
 * The handlers of the outbox dispatcher by event type (OUT-003), and which types may be dispatched at all.
 *
 * <p>A type is <b>dispatchable</b> if a handler is registered for it, or if the catalog names no handler for it
 * ({@link OutboxEventType#handlerRequired()} is {@code false}; such events are marked {@code PROCESSED} directly,
 * §6.8). A type whose catalog entry names a handler that is not registered is <b>waiting</b>: the dispatcher does
 * not claim its events, so they stay {@code PENDING} with {@code attempt_count = 0} — never falsely completed,
 * never retried into {@code DEAD_LETTER} — until the handler is deployed. Until PAY-002 this is {@code OrderCreated}.
 */
public final class OutboxEventHandlerRegistry {

    private final Map<OutboxEventType, OutboxEventHandler> handlers;
    private final Set<OutboxEventType> dispatchable;

    /** @throws IllegalStateException if two handlers are registered for the same type */
    public OutboxEventHandlerRegistry(Collection<? extends OutboxEventHandler> handlers) {
        Map<OutboxEventType, OutboxEventHandler> byType = new EnumMap<>(OutboxEventType.class);
        for (OutboxEventHandler handler : handlers) {
            OutboxEventHandler previous = byType.putIfAbsent(handler.eventType(), handler);
            if (previous != null) {
                throw new IllegalStateException("Two outbox handlers for " + handler.eventType().eventName() + ": "
                        + previous.getClass().getName() + " and " + handler.getClass().getName());
            }
        }
        this.handlers = Collections.unmodifiableMap(byType);
        Set<OutboxEventType> types = EnumSet.noneOf(OutboxEventType.class);
        for (OutboxEventType type : OutboxEventType.values()) {
            if (!type.handlerRequired() || byType.containsKey(type)) {
                types.add(type);
            }
        }
        this.dispatchable = Collections.unmodifiableSet(types);
    }

    /** The handler of {@code type}; empty for a type that is marked {@code PROCESSED} without one. */
    public Optional<OutboxEventHandler> handlerFor(OutboxEventType type) {
        return Optional.ofNullable(handlers.get(type));
    }

    /** The types the dispatcher claims. */
    public Set<OutboxEventType> dispatchableTypes() {
        return dispatchable;
    }

    /** The types whose catalog handler is not registered; their events wait as {@code PENDING}. */
    public Set<OutboxEventType> waitingTypes() {
        Set<OutboxEventType> waiting = EnumSet.allOf(OutboxEventType.class);
        waiting.removeAll(dispatchable);
        return waiting;
    }

    /** The registered handlers, by type. */
    public Map<OutboxEventType, OutboxEventHandler> handlers() {
        return handlers;
    }
}
