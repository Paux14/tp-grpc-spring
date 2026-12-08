package fr.ynov.shop.catalog;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.ListProductsRequest;
import fr.ynov.shop.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

@Service
public class CatalogGrpcService extends CatalogServiceGrpc.CatalogServiceImplBase {

    private final ProductRepository repository;
    private final CatalogProperties properties;

    public CatalogGrpcService(ProductRepository repository, CatalogProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<Product> responseObserver) {
        simulateLatency();
        String sku = request.getSku().trim();
        if (sku.isEmpty()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("La référence produit est obligatoire")
                    .asRuntimeException());
            return;
        }
        repository.findBySku(sku).ifPresentOrElse(
                product -> {
                    responseObserver.onNext(product);
                    responseObserver.onCompleted();
                },
                () -> responseObserver.onError(Status.NOT_FOUND
                        .withDescription("Produit inconnu : " + sku)
                        .asRuntimeException()));
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<Product> responseObserver) {
        Category category = request.getCategory();
        repository.findAll().stream()
                .filter(product -> category == Category.CATEGORY_UNSPECIFIED || product.getCategory() == category)
                .forEach(responseObserver::onNext);
        responseObserver.onCompleted();
    }

    private void simulateLatency() {
        long millis = properties.simulatedLatency().toMillis();
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
