package com.sylmel.inventory.internal;

import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.StockView;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService implements InventoryFacade {

    private final StockRepository stockRepository;
    private final Clock clock;

    public InventoryService(StockRepository stockRepository, Clock clock) {
        this.stockRepository = stockRepository;
        this.clock = clock;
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

    private static StockView toView(Stock stock) {
        return new StockView(
                stock.getSku(),
                stock.getTotalQuantity(),
                stock.getAvailableQuantity(),
                stock.getReservedQuantity(),
                stock.getSoldQuantity());
    }
}
