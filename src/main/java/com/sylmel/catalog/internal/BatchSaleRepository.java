package com.sylmel.catalog.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchSaleRepository extends JpaRepository<BatchSale, UUID> {

    Optional<BatchSale> findBySku(String sku);

    boolean existsBySku(String sku);
}
