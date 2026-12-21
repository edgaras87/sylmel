package com.sylmel.catalog.internal.web;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.sylmel.catalog.internal.BatchSaleService;

@RestController
@RequestMapping("/api/v1/batch-sales")
public class BatchSaleController {

    private final BatchSaleService batchSaleService;

    public BatchSaleController(BatchSaleService batchSaleService) {
        this.batchSaleService = batchSaleService;
    }

    @PostMapping
    public ResponseEntity<BatchSaleResponse> create(@Valid @RequestBody CreateBatchSaleRequest request) {
        BatchSaleResponse created = batchSaleService.createBatchSale(request);
        URI location = URI.create("/api/v1/batch-sales/" + created.id());
        return ResponseEntity.created(location).body(created);
    }

    @PostMapping("/{id}/open")
    public ResponseEntity<BatchSaleResponse> open(@PathVariable UUID id) {
        return ResponseEntity.ok(batchSaleService.openBatchSale(id));
    }

    @PostMapping("/{id}/close")
    public ResponseEntity<BatchSaleResponse> close(@PathVariable UUID id) {
        return ResponseEntity.ok(batchSaleService.closeBatchSale(id));
    }

    @GetMapping("/{sku}/availability")
    public ResponseEntity<BatchSaleAvailabilityResponse> availability(@PathVariable String sku) {
        return ResponseEntity.ok(batchSaleService.getAvailability(sku));
    }
}
