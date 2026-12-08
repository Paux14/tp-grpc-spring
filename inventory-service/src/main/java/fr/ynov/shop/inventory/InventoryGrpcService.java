package fr.ynov.shop.inventory;

import java.util.Map;
import java.util.TreeMap;

import fr.ynov.shop.inventory.v1.GetStockRequest;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseRequest;
import fr.ynov.shop.inventory.v1.ReleaseResponse;
import fr.ynov.shop.inventory.v1.ReserveRequest;
import fr.ynov.shop.inventory.v1.ReserveResponse;
import fr.ynov.shop.inventory.v1.RestockLine;
import fr.ynov.shop.inventory.v1.RestockSummary;
import fr.ynov.shop.inventory.v1.StockLevel;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

@Service
public class InventoryGrpcService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private final StockRepository repository;

    public InventoryGrpcService(StockRepository repository) {
        this.repository = repository;
    }

    @Override
    public void getStock(GetStockRequest request, StreamObserver<StockLevel> responseObserver) {
        String sku = request.getSku().trim();
        responseObserver.onNext(level(sku, repository.quantityOf(sku)));
        responseObserver.onCompleted();
    }

    @Override
    public void reserve(ReserveRequest request, StreamObserver<ReserveResponse> responseObserver) {
        String sku = request.getSku().trim();
        if (sku.isEmpty() || request.getQuantity() <= 0) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Une réservation exige une référence et une quantité strictement positive")
                    .asRuntimeException());
            return;
        }
        try {
            StockRepository.Reservation reservation = repository.reserve(sku, request.getQuantity());
            responseObserver.onNext(ReserveResponse.newBuilder()
                    .setReservationId(reservation.id())
                    .setSku(reservation.sku())
                    .setReservedQuantity(reservation.quantity())
                    .setRemainingQuantity(reservation.remaining())
                    .build());
            responseObserver.onCompleted();
        }
        catch (InsufficientStockException ex) {
            responseObserver.onError(Status.FAILED_PRECONDITION.withDescription(ex.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void release(ReleaseRequest request, StreamObserver<ReleaseResponse> responseObserver) {
        String reservationId = request.getReservationId();
        repository.release(reservationId).ifPresentOrElse(
                quantity -> {
                    responseObserver.onNext(ReleaseResponse.newBuilder().setReservationId(reservationId).build());
                    responseObserver.onCompleted();
                },
                () -> responseObserver.onError(Status.NOT_FOUND
                        .withDescription("Réservation inconnue : " + reservationId)
                        .asRuntimeException()));
    }

    @Override
    public StreamObserver<RestockLine> restock(StreamObserver<RestockSummary> responseObserver) {
        return new StreamObserver<>() {

            private final Map<String, Integer> levels = new TreeMap<>();
            private int lineCount;
            private int totalUnits;
            private boolean failed;

            @Override
            public void onNext(RestockLine line) {
                if (failed) {
                    return;
                }
                String sku = line.getSku().trim();
                if (sku.isEmpty() || line.getQuantity() <= 0) {
                    failed = true;
                    responseObserver.onError(Status.INVALID_ARGUMENT
                            .withDescription("Ligne de réapprovisionnement invalide : " + sku + " x " + line.getQuantity())
                            .asRuntimeException());
                    return;
                }
                levels.put(sku, repository.add(sku, line.getQuantity()));
                lineCount++;
                totalUnits += line.getQuantity();
            }

            @Override
            public void onError(Throwable t) {
            }

            @Override
            public void onCompleted() {
                if (failed) {
                    return;
                }
                RestockSummary.Builder summary = RestockSummary.newBuilder()
                        .setLineCount(lineCount)
                        .setTotalUnits(totalUnits);
                levels.keySet().forEach(sku -> summary.addLevels(level(sku, repository.quantityOf(sku))));
                responseObserver.onNext(summary.build());
                responseObserver.onCompleted();
            }
        };
    }

    private static StockLevel level(String sku, int quantity) {
        return StockLevel.newBuilder().setSku(sku).setQuantity(quantity).build();
    }
}
