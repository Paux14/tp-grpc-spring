package fr.ynov.shop.order;

import java.time.Duration;
import java.util.Map;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.Product;
import fr.ynov.shop.common.v1.Money;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

class FakeCatalogService extends CatalogServiceGrpc.CatalogServiceImplBase {

    private static final Map<String, Product> PRODUCTS = Map.of(
            "BOOK-001", product("BOOK-001", "Clean Architecture", Category.CATEGORY_BOOK, 3290),
            "BOOK-002", product("BOOK-002", "Designing Data-Intensive Applications", Category.CATEGORY_BOOK, 4590),
            "ELEC-001", product("ELEC-001", "Clavier mécanique", Category.CATEGORY_ELECTRONICS, 8990));

    private volatile Duration latency = Duration.ZERO;
    private volatile Status forcedFailure;

    void reset() {
        latency = Duration.ZERO;
        forcedFailure = null;
    }

    void latency(Duration latency) {
        this.latency = latency;
    }

    void failWith(Status status) {
        this.forcedFailure = status;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<Product> responseObserver) {
        if (!latency.isZero()) {
            try {
                Thread.sleep(latency.toMillis());
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        if (forcedFailure != null) {
            responseObserver.onError(forcedFailure.asRuntimeException());
            return;
        }
        Product product = PRODUCTS.get(request.getSku());
        if (product == null) {
            responseObserver.onError(Status.NOT_FOUND.withDescription("Produit inconnu : " + request.getSku())
                    .asRuntimeException());
            return;
        }
        responseObserver.onNext(product);
        responseObserver.onCompleted();
    }

    private static Product product(String sku, String name, Category category, long cents) {
        return Product.newBuilder()
                .setSku(sku)
                .setName(name)
                .setCategory(category)
                .setPrice(Money.newBuilder().setCurrencyCode("EUR").setAmountCents(cents))
                .build();
    }
}
