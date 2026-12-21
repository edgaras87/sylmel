package com.sylmel.inventory.internal.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Reservation r WHERE r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") UUID id);

    // Bounded batch + SKIP LOCKED prevents overlapping sweeps or concurrent webhooks from blocking on locked rows.
    @Query(
            value = """
            SELECT * FROM reservations
            WHERE status = 'ACTIVE'
              AND expires_at <= :now
            ORDER BY expires_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """,
            nativeQuery = true)
    List<Reservation> findExpiredActiveForUpdateSkipLocked(
            @Param("now") Instant now, @Param("batchSize") int batchSize);
}
