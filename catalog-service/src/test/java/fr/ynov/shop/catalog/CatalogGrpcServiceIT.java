package fr.ynov.shop.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.ArrayList;
import java.util.List;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.ListProductsRequest;
import fr.ynov.shop.catalog.v1.Product;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;

@SpringBootTest
@AutoConfigureTestGrpcTransport
class CatalogGrpcServiceIT {

    @Autowired
    private GrpcChannelFactory channels;

    private ManagedChannel channel;

    @BeforeEach
    void openChannel() {
        channel = channels.createChannel("catalog");
    }

    @AfterEach
    void closeChannel() {
        channel.shutdownNow();
    }

    private CatalogServiceGrpc.CatalogServiceBlockingStub stub() {
        return CatalogServiceGrpc.newBlockingStub(channel);
    }

    @Test
    void getProductReturnsKnownProduct() {
        Product product = stub().getProduct(GetProductRequest.newBuilder().setSku("BOOK-001").build());

        assertThat(product.getName()).isEqualTo("Clean Architecture");
        assertThat(product.getCategory()).isEqualTo(Category.CATEGORY_BOOK);
        assertThat(product.getPrice().getAmountCents()).isEqualTo(3290);
        assertThat(product.getPrice().getCurrencyCode()).isEqualTo("EUR");
    }

    @Test
    void getProductFailsWithNotFoundForUnknownSku() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> stub().getProduct(GetProductRequest.newBuilder().setSku("NOPE-404").build()))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
    }

    @Test
    void getProductFailsWithInvalidArgumentForEmptySku() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> stub().getProduct(GetProductRequest.newBuilder().setSku("  ").build()))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void listProductsStreamsEveryProduct() {
        List<Product> products = new ArrayList<>();
        stub().listProducts(ListProductsRequest.getDefaultInstance()).forEachRemaining(products::add);

        assertThat(products).extracting(Product::getSku)
                .containsExactly("BOOK-001", "BOOK-002", "ELEC-001", "ELEC-002", "CLOT-001");
    }

    @Test
    void listProductsFiltersByCategory() {
        List<Product> books = new ArrayList<>();
        stub().listProducts(ListProductsRequest.newBuilder().setCategory(Category.CATEGORY_BOOK).build())
                .forEachRemaining(books::add);

        assertThat(books).extracting(Product::getSku).containsExactly("BOOK-001", "BOOK-002");
    }
}
