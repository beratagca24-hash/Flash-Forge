package com.flashforge.support;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;

/**
 * An observation registry for unit tests that turns every observation into a timer, as the application does
 * (OPS-003): a test checks that a unit of work was observed with the expected {@code outcome}.
 */
public final class ObservedMeters {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ObservationRegistry observations = ObservationRegistry.create();

    public ObservedMeters() {
        observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
    }

    public ObservationRegistry observations() {
        return observations;
    }

    public SimpleMeterRegistry meters() {
        return meters;
    }

    /** How often the observation {@code name} stopped with the given tags (name, value, ...); 0 if never. */
    public long count(String name, String... tags) {
        Timer timer = meters.find(name).tags(tags).timer();
        return timer == null ? 0 : timer.count();
    }
}
