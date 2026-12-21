package com.sylmel.inventory.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.inventory.ReservationStatus;
import com.sylmel.shared.DomainException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class ReservationTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-17T10:02:00Z");

    @Test
    void createInitializesActiveReservationWithFifteenMinuteTtl() {
        Reservation reservation = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);

        assertThat(reservation.getId()).isNotNull();
        assertThat(reservation.getSku()).isEqualTo("BF-2026-500G");
        assertThat(reservation.getQuantity()).isEqualTo(2);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(reservation.getCreatedAt()).isEqualTo(T0);
        assertThat(reservation.getExpiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(15)));
        assertThat(reservation.getUpdatedAt()).isEqualTo(T0);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void createRejectsNonPositiveQuantity(int invalidQuantity) {
        assertThatThrownBy(() -> Reservation.create("BF-2026-500G", invalidQuantity, T0, Reservation.DEFAULT_TTL))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createRejectsNonPositiveTtl() {
        assertThatThrownBy(() -> Reservation.create("BF-2026-500G", 1, T0, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void releaseTransitionsActiveToReleased() {
        Reservation reservation = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);

        reservation.release(T1);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(reservation.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void releaseRejectsAlreadyReleasedReservation() {
        Reservation reservation = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);
        reservation.release(T1);

        assertThatThrownBy(() -> reservation.release(T1.plusSeconds(10)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test
    void commitTransitionsActiveToCommitted() {
        Reservation reservation = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);

        reservation.commit(T1);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.COMMITTED);
        assertThat(reservation.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void commitRejectsAlreadyCommittedOrReleasedReservation() {
        Reservation committed = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);
        committed.commit(T1);

        assertThatThrownBy(() -> committed.commit(T1.plusSeconds(10)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        Reservation released = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);
        released.release(T1);

        assertThatThrownBy(() -> released.commit(T1.plusSeconds(10)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test
    void expireTransitionsActiveToExpiredAtOrAfterExpiresAt() {
        Reservation reservation = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);
        Instant atExpiry = reservation.getExpiresAt();

        reservation.expire(atExpiry);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(reservation.getUpdatedAt()).isEqualTo(atExpiry);
    }

    @Test
    void expireRejectsBeforeExpiresAt() {
        Reservation reservation = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);
        Instant beforeExpiry = reservation.getExpiresAt().minusMillis(1);

        assertThatThrownBy(() -> reservation.expire(beforeExpiry))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("RESERVATION_NOT_EXPIRED");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test
    void expireRejectsAlreadyTerminalReservation() {
        Reservation committed = Reservation.create("BF-2026-500G", 2, T0, Reservation.DEFAULT_TTL);
        committed.commit(T1);

        assertThatThrownBy(() -> committed.expire(committed.getExpiresAt()))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }
}
