package fr.ynov.shop.order;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseRequest;
import fr.ynov.shop.inventory.v1.ReleaseResponse;
import fr.ynov.shop.inventory.v1.ReserveRequest;
import fr.ynov.shop.inventory.v1.ReserveResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

class FakeInventoryService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private record Reservation(String sku, int quantity) {
    }

    private final Map<String, Integer> stock = new ConcurrentHashMap<>();
    private final Map<String, Reservation> reservations = new ConcurrentHashMap<>();

    synchronized void reset() {
        stock.clear();
        reservations.clear();
        stock.put("BOOK-001", 10);
        stock.put("BOOK-002", 3);
        stock.put("ELEC-001", 5);
    }

    int stockOf(String sku) {
        return stock.getOrDefault(sku, 0);
    }

    @Override
    public synchronized void reserve(ReserveRequest request, StreamObserver<ReserveResponse> responseObserver) {
        int available = stockOf(request.getSku());
        if (available < request.getQuantity()) {
            responseObserver.onError(Status.FAILED_PRECONDITION
                    .withDescription("Stock insuffisant pour " + request.getSku())
                    .asRuntimeException());
            return;
        }
        int remaining = available - request.getQuantity();
        stock.put(request.getSku(), remaining);
        String id = UUID.randomUUID().toString();
        reservations.put(id, new Reservation(request.getSku(), request.getQuantity()));
        responseObserver.onNext(ReserveResponse.newBuilder()
                .setReservationId(id)
                .setSku(request.getSku())
                .setReservedQuantity(request.getQuantity())
                .setRemainingQuantity(remaining)
                .build());
        responseObserver.onCompleted();
    }

    @Override
    public synchronized void release(ReleaseRequest request, StreamObserver<ReleaseResponse> responseObserver) {
        Reservation reservation = reservations.remove(request.getReservationId());
        if (reservation == null) {
            responseObserver.onError(Status.NOT_FOUND.asRuntimeException());
            return;
        }
        stock.merge(reservation.sku(), reservation.quantity(), Integer::sum);
        responseObserver.onNext(ReleaseResponse.newBuilder().setReservationId(request.getReservationId()).build());
        responseObserver.onCompleted();
    }
}
