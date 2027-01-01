package com.sylmel.inventory.internal.application;

import com.sylmel.inventory.CommitOutcome;
import com.sylmel.inventory.CommitReservationResult;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationExpiredEvent;
import com.sylmel.inventory.ReservationStatus;
import com.sylmel.inventory.ReservationView;
import com.sylmel.inventory.StockView;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sylmel.inventory.internal.domain.Reservation;
import com.sylmel.inventory.internal.domain.ReservationRepository;
import com.sylmel.inventory.internal.domain.Stock;
import com.sylmel.inventory.internal.domain.StockRepository;

@Service
public class InventoryService implements InventoryFacade {

    private final StockRepository stockRepository;
    private final ReservationRepository reservationRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final int expirySweepBatchSize;

    public InventoryService(
            StockRepository stockRepository,
            ReservationRepository reservationRepository,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            @Value("${sylmel.inventory.expiry-sweep-batch-size:50}") int expirySweepBatchSize) {
        this.stockRepository = stockRepository;
        this.reservationRepository = reservationRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.expirySweepBatchSize = expirySweepBatchSize;
    }

    @Override
    @Transactional
    public StockView initializeStock(String sku, int initialQuantity) {
        if (stockRepository.existsById(sku)) {
            throw new DomainException(
                    "STOCK_ALREADY_EXISTS",
                    HttpStatus.CONFLICT,
                    "Stock already initialized for SKU: " + sku);
        }
        Stock stock = Stock.initialize(sku, initialQuantity, clock.instant());
        Stock saved = stockRepository.save(stock);
        return toView(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public StockView getStock(String sku) {
        Stock stock = stockRepository
                .findById(sku)
                .orElseThrow(() -> new DomainException(
                        "STOCK_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Stock not found for SKU: " + sku));
        return toView(stock);
    }

    @Override
    @Transactional
    public ReservationView reserveStock(String sku, int quantity) {
        // Serialize hot-row Stock updates in PostgreSQL via SELECT ... FOR UPDATE (ADR 0001).
        Stock stock = stockRepository
                .findBySkuForUpdate(sku)
                .orElseThrow(() -> new DomainException(
                        "STOCK_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Stock not found for SKU: " + sku));
        Instant now = clock.instant();

        stock.reserve(quantity, now);
        stockRepository.save(stock);

        Reservation reservation = Reservation.create(stock.getSku(), quantity, now, Reservation.DEFAULT_TTL);
        Reservation saved = reservationRepository.save(reservation);
        return toView(saved);
    }

    @Override
    @Transactional
    public CommitReservationResult commitReservation(UUID reservationId) {
        // Global lock order: Reservation -> Stock -> Order (ADR 0002) prevents AB-BA deadlocks with expiry sweeps.
        Reservation reservation = reservationRepository
                .findByIdForUpdate(reservationId)
                .orElseThrow(() -> new DomainException(
                        "RESERVATION_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Reservation not found: " + reservationId));
        // Capture decision time after acquiring the row lock so on-touch expiry reflects post-wait time.
        Instant now = clock.instant();

        if (reservation.getStatus() == ReservationStatus.EXPIRED) {
            return new CommitReservationResult(toView(reservation), CommitOutcome.ALREADY_EXPIRED);
        }
        if (reservation.getStatus() == ReservationStatus.RELEASED) {
            return new CommitReservationResult(toView(reservation), CommitOutcome.ALREADY_RELEASED);
        }
        if (reservation.getStatus() == ReservationStatus.COMMITTED) {
            return new CommitReservationResult(toView(reservation), CommitOutcome.ALREADY_COMMITTED);
        }

        // On-touch expiry guard (ADR 0002): enforce strict now < expiresAt even before the background sweeper runs.
        if (!now.isBefore(reservation.getExpiresAt())) {
            reservation.expire(now);
            Stock stock = lockStockOrThrow(reservation.getSku());
            stock.release(reservation.getQuantity(), now);

            stockRepository.save(stock);
            Reservation saved = reservationRepository.save(reservation);
            return new CommitReservationResult(toView(saved), CommitOutcome.EXPIRED_ON_TOUCH);
        }

        reservation.commit(now);

        // Lock Stock row consistently with reserveStock/releaseReservation so concurrent updates cannot be lost (ADR 0001).
        Stock stock = lockStockOrThrow(reservation.getSku());
        stock.commit(reservation.getQuantity(), now);

        stockRepository.save(stock);
        Reservation saved = reservationRepository.save(reservation);
        return new CommitReservationResult(toView(saved), CommitOutcome.COMMITTED);
    }

    @Override
    @Transactional
    public ReservationView releaseReservation(UUID reservationId) {
        Instant now = clock.instant();
        Reservation reservation = reservationRepository
                .findByIdForUpdate(reservationId)
                .orElseThrow(() -> new DomainException(
                        "RESERVATION_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Reservation not found: " + reservationId));

        reservation.release(now);

        // Lock Stock row consistently with reserveStock so concurrent reserve+release cannot lose updates (ADR 0001).
        Stock stock = lockStockOrThrow(reservation.getSku());
        stock.release(reservation.getQuantity(), now);

        stockRepository.save(stock);
        Reservation saved = reservationRepository.save(reservation);
        return toView(saved);
    }

    @Override
    @Transactional
    public boolean releaseReservationIfActive(UUID reservationId) {
        Instant now = clock.instant();
        Reservation reservation = reservationRepository
                .findByIdForUpdate(reservationId)
                .orElseThrow(() -> new DomainException(
                        "RESERVATION_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Reservation not found: " + reservationId));

        if (reservation.getStatus() != ReservationStatus.ACTIVE) {
            return false;
        }

        reservation.release(now);
        Stock stock = lockStockOrThrow(reservation.getSku());
        stock.release(reservation.getQuantity(), now);

        stockRepository.save(stock);
        reservationRepository.save(reservation);
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public ReservationView getReservation(UUID reservationId) {
        Reservation reservation = reservationRepository
                .findById(reservationId)
                .orElseThrow(() -> new DomainException(
                        "RESERVATION_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Reservation not found: " + reservationId));
        return toView(reservation);
    }

    @Override
    @Transactional
    public int expireStaleReservations() {
        Instant now = clock.instant();
        List<Reservation> expired =
                reservationRepository.findExpiredActiveForUpdateSkipLocked(now, expirySweepBatchSize);
        if (expired.isEmpty()) {
            return 0;
        }

        // Lock distinct stocks in sorted SKU order up front to prevent AB-BA deadlocks across overlapping sweeps (ADR 0001).
        List<String> sortedSkus = expired.stream()
                .map(Reservation::getSku)
                .distinct()
                .sorted()
                .toList();
        Map<String, Stock> lockedStocks = new HashMap<>(sortedSkus.size());
        for (String sku : sortedSkus) {
            lockedStocks.put(sku, lockStockOrThrow(sku));
        }

        for (Reservation reservation : expired) {
            reservation.expire(now);

            Stock stock = lockedStocks.get(reservation.getSku());
            stock.release(reservation.getQuantity(), now);

            stockRepository.save(stock);
            reservationRepository.save(reservation);

            eventPublisher.publishEvent(new ReservationExpiredEvent(
                    reservation.getId(), reservation.getSku(), reservation.getQuantity(), now));
        }

        return expired.size();
    }

    private Stock lockStockOrThrow(String sku) {
        return stockRepository
                .findBySkuForUpdate(sku)
                .orElseThrow(() -> new IllegalStateException("Stock missing for existing reservation SKU: " + sku));
    }

    private static StockView toView(Stock stock) {
        return new StockView(
                stock.getSku(),
                stock.getTotalQuantity(),
                stock.getAvailableQuantity(),
                stock.getReservedQuantity(),
                stock.getSoldQuantity());
    }

    private static ReservationView toView(Reservation reservation) {
        return new ReservationView(
                reservation.getId(),
                reservation.getSku(),
                reservation.getQuantity(),
                reservation.getStatus(),
                reservation.getCreatedAt(),
                reservation.getExpiresAt(),
                reservation.getUpdatedAt());
    }
}
