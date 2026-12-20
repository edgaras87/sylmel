package com.sylmel;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public class MutableClock extends Clock {

    private final AtomicReference<Instant> currentInstant;
    private final ZoneId zone;

    public MutableClock(Instant initialInstant, ZoneId zone) {
        this.currentInstant = new AtomicReference<>(truncateToMicros(Objects.requireNonNull(initialInstant)));
        this.zone = Objects.requireNonNull(zone);
    }

    public static MutableClock systemUtcNow() {
        return new MutableClock(Instant.now(), ZoneOffset.UTC);
    }

    public void setInstant(Instant instant) {
        currentInstant.set(truncateToMicros(Objects.requireNonNull(instant)));
    }

    public void advance(Duration duration) {
        Objects.requireNonNull(duration, "duration must not be null");
        currentInstant.updateAndGet(now -> truncateToMicros(now.plus(duration)));
    }

    public void resetToNow() {
        setInstant(Instant.now());
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableClock(instant(), zone);
    }

    @Override
    public Instant instant() {
        return currentInstant.get();
    }

    private static Instant truncateToMicros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
