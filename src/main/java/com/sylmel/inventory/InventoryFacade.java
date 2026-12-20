package com.sylmel.inventory;

import java.util.UUID;

public interface InventoryFacade {

    StockView initializeStock(String sku, int initialQuantity);

    StockView getStock(String sku);

    ReservationView reserveStock(String sku, int quantity);

    CommitReservationResult commitReservation(UUID reservationId);

    ReservationView releaseReservation(UUID reservationId);

    boolean releaseReservationIfActive(UUID reservationId);

    ReservationView getReservation(UUID reservationId);

    int expireStaleReservations();
}
