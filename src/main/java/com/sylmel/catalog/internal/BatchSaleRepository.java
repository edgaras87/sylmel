package com.sylmel.catalog.internal;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BatchSaleRepository extends JpaRepository<BatchSale, UUID> {

    Optional<BatchSale> findBySku(String sku);

    boolean existsBySku(String sku);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM BatchSale b WHERE b.id = :id")
    Optional<BatchSale> findByIdForUpdate(@Param("id") UUID id);
}
