package fr.ynov.shop.inventory;

public class InsufficientStockException extends RuntimeException {

    public InsufficientStockException(String sku, int requested, int available) {
        super("Stock insuffisant pour " + sku + " : demandé " + requested + ", disponible " + available);
    }
}
