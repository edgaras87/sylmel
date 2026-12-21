package com.sylmel.ordering.internal.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    // Scalar projection avoids populating Hibernate's L1 cache before a later FOR UPDATE load.
    @Query("SELECT o.reservationId FROM Order o WHERE o.id = :id")
    Optional<UUID> findReservationIdById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.reservationId = :reservationId")
    Optional<Order> findByReservationIdForUpdate(@Param("reservationId") UUID reservationId);
}
