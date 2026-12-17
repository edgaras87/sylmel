package com.sylmel.inventory;

public interface InventoryFacade {

    StockView initializeStock(String sku, int initialQuantity);

    StockView getStock(String sku);
}
