package com.sylmel.inventory;

public record StockView(
        String sku,
        int totalQuantity,
        int availableQuantity,
        int reservedQuantity,
        int soldQuantity) {}
