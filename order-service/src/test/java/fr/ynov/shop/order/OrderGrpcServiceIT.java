package fr.ynov.shop.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import fr.ynov.shop.order.v1.CreateOrderRequest;
import fr.ynov.shop.order.v1.GetOrderRequest;
import fr.ynov.shop.order.v1.Order;
import fr.ynov.shop.order.v1.OrderLine;
import fr.ynov.shop.order.v1.OrderLineRequest;
import fr.ynov.shop.order.v1.OrderServiceGrpc;
import fr.ynov.shop.order.v1.OrderStatus;
import fr.ynov.shop.order.v1.PlaceOrderResult;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@AutoConfigureTestGrpcTransport
@ActiveProfiles("test")
class OrderGrpcServiceIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeServices {

        @Bean
        FakeCatalogService fakeCatalogService() {
            return new FakeCatalogService();
        }

        @Bean
        FakeInventoryService fakeInventoryService() {
            return new FakeInventoryService();
        }
    }

    @Autowired
    private GrpcChannelFactory channels;

    private ManagedChannel channel;

    @BeforeEach
    void openChannel() {
        channel = channels.createChannel("order");
    }

    @AfterEach
    void closeChannel() {
        channel.shutdownNow();
    }

    @Autowired
    private FakeCatalogService catalog;

    @Autowired
    private FakeInventoryService inventory;

    @BeforeEach
    void resetFakes() {
        catalog.reset();
        inventory.reset();
    }

    private OrderServiceGrpc.OrderServiceBlockingStub blocking() {
        return OrderServiceGrpc.newBlockingStub(channel);
    }

    private static OrderLineRequest line(String sku, int quantity) {
        return OrderLineRequest.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static CreateOrderRequest order(OrderLineRequest... lines) {
        return CreateOrderRequest.newBuilder().setCustomerId("client-42").addAllLines(List.of(lines)).build();
    }

    private static String errorSource(StatusRuntimeException ex) {
        return ex.getTrailers().get(OrderException.ERROR_SOURCE_KEY);
    }

    @Test
    void createOrderComputesAmountsAndReservesStock() {
        Order order = blocking().createOrder(order(line("BOOK-001", 2), line("ELEC-001", 1)));

        assertThat(order.getOrderId()).isNotBlank();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.ORDER_STATUS_CONFIRMED);
        assertThat(order.getCreatedAt().getSeconds()).isPositive();
        assertThat(order.getTotal().getAmountCents()).isEqualTo(15570);
        assertThat(order.getTotal().getCurrencyCode()).isEqualTo("EUR");
        assertThat(order.getLinesList()).extracting(OrderLine::getProductName)
                .containsExactly("Clean Architecture", "Clavier mécanique");
        assertThat(order.getLines(0).getLineTotal().getAmountCents()).isEqualTo(6580);
        assertThat(order.getLinesList()).allSatisfy(l -> assertThat(l.getReservationId()).isNotBlank());
        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(8);
        assertThat(inventory.stockOf("ELEC-001")).isEqualTo(4);
    }

    @Test
    void getOrderReturnsTheCreatedOrder() {
        Order created = blocking().createOrder(order(line("BOOK-001", 1)));

        Order read = blocking().getOrder(GetOrderRequest.newBuilder().setOrderId(created.getOrderId()).build());

        assertThat(read).isEqualTo(created);
    }

    @Test
    void getOrderFailsWithNotFoundForUnknownOrder() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().getOrder(GetOrderRequest.newBuilder().setOrderId("inconnue").build()))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
    }

    @Test
    void unknownProductIsReportedAsNotFoundFromCatalog() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().createOrder(order(line("NOPE-404", 1))))
                .satisfies(ex -> {
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND);
                    assertThat(ex.getStatus().getDescription()).startsWith("[catalog-service]");
                    assertThat(errorSource(ex)).isEqualTo("catalog-service");
                });
    }

    @Test
    void orderWithOneUnservableLineReservesNothing() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().createOrder(order(line("BOOK-001", 1), line("BOOK-002", 5))))
                .satisfies(ex -> {
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
                    assertThat(errorSource(ex)).isEqualTo("inventory-service");
                });
        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(10);
        assertThat(inventory.stockOf("BOOK-002")).isEqualTo(3);
    }

    @Test
    void orderWithoutLinesIsInvalid() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().createOrder(order()))
                .satisfies(ex -> {
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
                    assertThat(errorSource(ex)).isEqualTo("order-service");
                });
    }

    @Test
    void orderWithInvalidQuantityIsInvalid() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().createOrder(order(line("BOOK-001", 0))))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void unavailableCatalogIsPropagated() {
        catalog.failWith(Status.UNAVAILABLE.withDescription("catalogue arrêté"));

        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().createOrder(order(line("BOOK-001", 1))))
                .satisfies(ex -> {
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
                    assertThat(errorSource(ex)).isEqualTo("catalog-service");
                });
        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(10);
    }

    @Test
    void slowCatalogTriggersDeadlineExceeded() {
        catalog.latency(Duration.ofSeconds(2));

        long start = System.nanoTime();
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().createOrder(order(line("BOOK-001", 1))))
                .satisfies(ex -> {
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.DEADLINE_EXCEEDED);
                    assertThat(errorSource(ex)).isEqualTo("catalog-service");
                });
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isBetween(Duration.ofMillis(250), Duration.ofMillis(1500));
    }

    @Test
    void placeOrdersAnswersEachOrderWithoutStoppingOnErrors() throws Exception {
        List<PlaceOrderResult> results = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        StreamObserver<CreateOrderRequest> requests = OrderServiceGrpc.newStub(channel)
                .placeOrders(new StreamObserver<>() {
                    @Override
                    public void onNext(PlaceOrderResult value) {
                        results.add(value);
                    }

                    @Override
                    public void onError(Throwable t) {
                        done.countDown();
                    }

                    @Override
                    public void onCompleted() {
                        done.countDown();
                    }
                });

        requests.onNext(order(line("BOOK-001", 1)));
        requests.onNext(order(line("NOPE-404", 1)));
        requests.onNext(order(line("CLOT-001", 0)));
        requests.onNext(order(line("ELEC-001", 2)));
        requests.onCompleted();

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(results).extracting(PlaceOrderResult::getIndex).containsExactly(0, 1, 2, 3);
        assertThat(results).extracting(PlaceOrderResult::getResultCase).containsExactly(
                PlaceOrderResult.ResultCase.ORDER,
                PlaceOrderResult.ResultCase.ERROR,
                PlaceOrderResult.ResultCase.ERROR,
                PlaceOrderResult.ResultCase.ORDER);
        assertThat(results.get(1).getError().getCode()).isEqualTo("NOT_FOUND");
        assertThat(results.get(1).getError().getSource()).isEqualTo("catalog-service");
        assertThat(results.get(2).getError().getCode()).isEqualTo("INVALID_ARGUMENT");
        assertThat(inventory.stockOf("ELEC-001")).isEqualTo(3);
    }
}
