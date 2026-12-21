package com.sylmel.inventory.internal.application;

import com.sylmel.inventory.InventoryFacade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReservationExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryScheduler.class);

    private final InventoryFacade inventoryFacade;

    public ReservationExpiryScheduler(InventoryFacade inventoryFacade) {
        this.inventoryFacade = inventoryFacade;
    }

    @Scheduled(fixedDelayString = "${sylmel.inventory.expiry-sweep-delay:PT30S}")
    public void sweepExpiredReservations() {
        int expiredCount = inventoryFacade.expireStaleReservations();
        if (expiredCount > 0) {
            log.info("Expired {} stale reservation(s)", expiredCount);
        }
    }
}
