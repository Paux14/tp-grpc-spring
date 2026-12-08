package fr.ynov.shop.catalog;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.Product;
import fr.ynov.shop.common.v1.Money;
import org.springframework.stereotype.Repository;

@Repository
public class ProductRepository {

    private final Map<String, Product> products = new LinkedHashMap<>();

    public ProductRepository() {
        add("BOOK-001", "Clean Architecture", "A Craftsman's Guide to Software Structure and Design", Category.CATEGORY_BOOK, 3290);
        add("BOOK-002", "Designing Data-Intensive Applications", "The Big Ideas Behind Reliable, Scalable, and Maintainable Systems", Category.CATEGORY_BOOK, 4590);
        add("ELEC-001", "Clavier mécanique", "Clavier mécanique switches rouges", Category.CATEGORY_ELECTRONICS, 8990);
        add("ELEC-002", "Souris sans fil", "Souris sans fil ergonomique", Category.CATEGORY_ELECTRONICS, 2990);
        add("CLOT-001", "Sweat gRPC", "Sweat à capuche gRPC", Category.CATEGORY_CLOTHING, 3900);
    }

    private void add(String sku, String name, String description, Category category, long priceCents) {
        products.put(sku, Product.newBuilder()
                .setSku(sku)
                .setName(name)
                .setDescription(description)
                .setCategory(category)
                .setPrice(Money.newBuilder().setCurrencyCode("EUR").setAmountCents(priceCents))
                .build());
    }

    public Optional<Product> findBySku(String sku) {
        return Optional.ofNullable(products.get(sku));
    }

    public Collection<Product> findAll() {
        return products.values();
    }
}
