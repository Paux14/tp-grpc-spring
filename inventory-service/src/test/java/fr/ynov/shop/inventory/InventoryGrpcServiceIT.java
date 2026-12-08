package fr.ynov.shop.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.groups.Tuple.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import fr.ynov.shop.inventory.v1.GetStockRequest;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseRequest;
import fr.ynov.shop.inventory.v1.ReserveRequest;
import fr.ynov.shop.inventory.v1.ReserveResponse;
import fr.ynov.shop.inventory.v1.RestockLine;
import fr.ynov.shop.inventory.v1.RestockSummary;
import fr.ynov.shop.inventory.v1.StockLevel;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest
@AutoConfigureTestGrpcTransport
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class InventoryGrpcServiceIT {

    @Autowired
    private GrpcChannelFactory channels;

    private ManagedChannel channel;

    @BeforeEach
    void openChannel() {
        channel = channels.createChannel("inventory");
    }

    @AfterEach
    void closeChannel() {
        channel.shutdownNow();
    }

    private InventoryServiceGrpc.InventoryServiceBlockingStub blocking() {
        return InventoryServiceGrpc.newBlockingStub(channel);
    }

    private InventoryServiceGrpc.InventoryServiceStub async() {
        return InventoryServiceGrpc.newStub(channel);
    }

    private int stockOf(String sku) {
        return blocking().getStock(GetStockRequest.newBuilder().setSku(sku).build()).getQuantity();
    }

    private ReserveRequest reserve(String sku, int quantity) {
        return ReserveRequest.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    @Test
    void getStockReturnsInitialQuantity() {
        assertThat(stockOf("BOOK-001")).isEqualTo(10);
        assertThat(stockOf("ELEC-002")).isZero();
    }

    @Test
    void getStockReturnsZeroForUnknownSku() {
        assertThat(stockOf("UNKNOWN-1")).isZero();
    }

    @Test
    void reserveDecrementsStock() {
        ReserveResponse response = blocking().reserve(reserve("BOOK-001", 2));

        assertThat(response.getReservationId()).isNotBlank();
        assertThat(response.getRemainingQuantity()).isEqualTo(8);
        assertThat(stockOf("BOOK-001")).isEqualTo(8);
    }

    @Test
    void reserveFailsWithFailedPreconditionWhenStockIsInsufficient() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().reserve(reserve("BOOK-002", 5)))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION));
        assertThat(stockOf("BOOK-002")).isEqualTo(3);
    }

    @Test
    void reserveFailsWithInvalidArgumentForIncoherentRequest() {
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().reserve(reserve("BOOK-001", 0)))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().reserve(reserve("", 1)))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void releaseRestoresReservedQuantity() {
        ReserveResponse response = blocking().reserve(reserve("CLOT-001", 4));
        assertThat(stockOf("CLOT-001")).isEqualTo(16);

        blocking().release(ReleaseRequest.newBuilder().setReservationId(response.getReservationId()).build());

        assertThat(stockOf("CLOT-001")).isEqualTo(20);
        assertThatExceptionOfType(StatusRuntimeException.class)
                .isThrownBy(() -> blocking().release(
                        ReleaseRequest.newBuilder().setReservationId(response.getReservationId()).build()))
                .satisfies(ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
    }

    @Test
    void concurrentReservationsNeverProduceNegativeStock() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(() -> {
                try {
                    blocking().reserve(reserve("ELEC-001", 1));
                    return true;
                }
                catch (StatusRuntimeException ex) {
                    return false;
                }
            });
        }
        long successes = 0;
        for (Future<Boolean> future : pool.invokeAll(tasks)) {
            if (future.get()) {
                successes++;
            }
        }
        pool.shutdown();

        assertThat(successes).isEqualTo(5);
        assertThat(stockOf("ELEC-001")).isZero();
    }

    @Test
    void restockReturnsSummary() throws Exception {
        RecordingObserver<RestockSummary> responses = new RecordingObserver<>();
        StreamObserver<RestockLine> requests = async().restock(responses);
        requests.onNext(RestockLine.newBuilder().setSku("ELEC-002").setQuantity(5).build());
        requests.onNext(RestockLine.newBuilder().setSku("ELEC-002").setQuantity(3).build());
        requests.onNext(RestockLine.newBuilder().setSku("NEW-001").setQuantity(7).build());
        requests.onCompleted();

        RestockSummary summary = responses.awaitSingle();
        assertThat(summary.getLineCount()).isEqualTo(3);
        assertThat(summary.getTotalUnits()).isEqualTo(15);
        assertThat(summary.getLevelsList())
                .extracting(StockLevel::getSku, StockLevel::getQuantity)
                .containsExactlyInAnyOrder(
                        tuple("ELEC-002", 8),
                        tuple("NEW-001", 7));
        assertThat(stockOf("NEW-001")).isEqualTo(7);
    }

    @Test
    void restockRejectsInvalidLine() throws Exception {
        RecordingObserver<RestockSummary> responses = new RecordingObserver<>();
        StreamObserver<RestockLine> requests = async().restock(responses);
        requests.onNext(RestockLine.newBuilder().setSku("BOOK-001").setQuantity(-1).build());
        requests.onCompleted();

        assertThat(responses.awaitError().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    static class RecordingObserver<T> implements StreamObserver<T> {

        private final List<T> values = new ArrayList<>();
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile Throwable error;

        @Override
        public void onNext(T value) {
            values.add(value);
        }

        @Override
        public void onError(Throwable t) {
            error = t;
            done.countDown();
        }

        @Override
        public void onCompleted() {
            done.countDown();
        }

        T awaitSingle() throws InterruptedException {
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(error).isNull();
            assertThat(values).hasSize(1);
            return values.getFirst();
        }

        Status awaitError() throws InterruptedException {
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            return Status.fromThrowable(error);
        }
    }
}
