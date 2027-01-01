package com.sylmel.catalog.internal;

import com.sylmel.catalog.BatchSaleView;
import com.sylmel.catalog.CatalogFacade;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.StockView;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sylmel.catalog.internal.web.BatchSaleAvailabilityResponse;
import com.sylmel.catalog.internal.web.BatchSaleResponse;
import com.sylmel.catalog.internal.web.CreateBatchSaleRequest;

@Service
public class BatchSaleService implements CatalogFacade {

    private final BatchSaleRepository batchSaleRepository;
    private final InventoryFacade inventoryFacade;
    private final Clock clock;

    public BatchSaleService(
            BatchSaleRepository batchSaleRepository,
            InventoryFacade inventoryFacade,
            Clock clock) {
        this.batchSaleRepository = batchSaleRepository;
        this.inventoryFacade = inventoryFacade;
        this.clock = clock;
    }

    @Transactional
    public BatchSaleResponse createBatchSale(CreateBatchSaleRequest request) {
        String normalizedSku = request.sku().trim();
        if (batchSaleRepository.existsBySku(normalizedSku)) {
            throw new DomainException(
                    "BATCH_SALE_ALREADY_EXISTS",
                    HttpStatus.CONFLICT,
                    "Batch sale already exists for SKU: " + normalizedSku);
        }

        BatchSale batchSale = BatchSale.schedule(
                normalizedSku, request.name(), request.unitPriceCents(), clock.instant());
        BatchSale saved;
        try {
            saved = batchSaleRepository.saveAndFlush(batchSale);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateSkuViolation(ex)) {
                throw new DomainException(
                        "BATCH_SALE_ALREADY_EXISTS",
                        HttpStatus.CONFLICT,
                        "Batch sale already exists for SKU: " + normalizedSku);
            }
            throw ex;
        }
        StockView stock = inventoryFacade.initializeStock(saved.getSku(), request.initialQuantity());

        return toResponse(saved, stock);
    }

    @Transactional
    public BatchSaleResponse openBatchSale(UUID id) {
        // Lock row so concurrent open/close transitions serialize under READ COMMITTED.
        BatchSale batchSale = findForUpdateOrThrow(id);
        batchSale.open(clock.instant());
        BatchSale saved = batchSaleRepository.save(batchSale);
        StockView stock = inventoryFacade.getStock(saved.getSku());
        return toResponse(saved, stock);
    }

    @Transactional
    public BatchSaleResponse closeBatchSale(UUID id) {
        // Lock row so concurrent open/close transitions serialize under READ COMMITTED.
        BatchSale batchSale = findForUpdateOrThrow(id);
        batchSale.close(clock.instant());
        BatchSale saved = batchSaleRepository.save(batchSale);
        StockView stock = inventoryFacade.getStock(saved.getSku());
        return toResponse(saved, stock);
    }

    @Transactional(readOnly = true)
    public BatchSaleAvailabilityResponse getAvailability(String sku) {
        BatchSale batchSale = batchSaleRepository
                .findBySku(sku)
                .orElseThrow(() -> notFound("SKU", sku));
        StockView stock = inventoryFacade.getStock(sku);

        return new BatchSaleAvailabilityResponse(
                batchSale.getId(),
                batchSale.getSku(),
                batchSale.getName(),
                batchSale.getStatus(),
                batchSale.getUnitPriceCents(),
                batchSale.getCurrency(),
                stock.availableQuantity());
    }

    @Override
    @Transactional(readOnly = true)
    public BatchSaleView getBySku(String sku) {
        BatchSale batchSale = batchSaleRepository
                .findBySku(sku)
                .orElseThrow(() -> notFound("SKU", sku));
        return toView(batchSale);
    }

    private BatchSale findForUpdateOrThrow(UUID id) {
        return batchSaleRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> notFound("ID", id.toString()));
    }

    private static boolean isDuplicateSkuViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException cve
                    && "uq_batch_sales_sku".equalsIgnoreCase(cve.getConstraintName())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static DomainException notFound(String field, String value) {
        return new DomainException(
                "BATCH_SALE_NOT_FOUND",
                HttpStatus.NOT_FOUND,
                "Batch sale not found for " + field + ": " + value);
    }

    private static BatchSaleResponse toResponse(BatchSale sale, StockView stock) {
        return new BatchSaleResponse(
                sale.getId(),
                sale.getSku(),
                sale.getName(),
                sale.getUnitPriceCents(),
                sale.getCurrency(),
                sale.getStatus(),
                stock.totalQuantity(),
                stock.availableQuantity(),
                sale.getCreatedAt(),
                sale.getOpenedAt(),
                sale.getClosedAt());
    }

    private static BatchSaleView toView(BatchSale sale) {
        return new BatchSaleView(
                sale.getId(),
                sale.getSku(),
                sale.getName(),
                sale.getUnitPriceCents(),
                sale.getCurrency(),
                sale.getStatus(),
                sale.getCreatedAt(),
                sale.getOpenedAt(),
                sale.getClosedAt());
    }
}
