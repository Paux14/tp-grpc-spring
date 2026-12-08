package fr.ynov.shop.order;

import fr.ynov.shop.order.v1.CreateOrderRequest;
import fr.ynov.shop.order.v1.GetOrderRequest;
import fr.ynov.shop.order.v1.Order;
import fr.ynov.shop.order.v1.OrderError;
import fr.ynov.shop.order.v1.OrderServiceGrpc;
import fr.ynov.shop.order.v1.PlaceOrderResult;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class OrderGrpcService extends OrderServiceGrpc.OrderServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(OrderGrpcService.class);

    private final OrderProcessor processor;

    public OrderGrpcService(OrderProcessor processor) {
        this.processor = processor;
    }

    @Override
    public void createOrder(CreateOrderRequest request, StreamObserver<Order> responseObserver) {
        try {
            responseObserver.onNext(processor.create(request));
            responseObserver.onCompleted();
        }
        catch (OrderException ex) {
            responseObserver.onError(ex.toStatusException());
        }
    }

    @Override
    public void getOrder(GetOrderRequest request, StreamObserver<Order> responseObserver) {
        try {
            responseObserver.onNext(processor.get(request.getOrderId()));
            responseObserver.onCompleted();
        }
        catch (OrderException ex) {
            responseObserver.onError(ex.toStatusException());
        }
    }

    @Override
    public StreamObserver<CreateOrderRequest> placeOrders(StreamObserver<PlaceOrderResult> responseObserver) {
        return new StreamObserver<>() {

            private int index;

            @Override
            public void onNext(CreateOrderRequest request) {
                PlaceOrderResult.Builder result = PlaceOrderResult.newBuilder().setIndex(index++);
                try {
                    result.setOrder(processor.create(request));
                }
                catch (OrderException ex) {
                    result.setError(OrderError.newBuilder()
                            .setCode(ex.code().name())
                            .setMessage(ex.getMessage())
                            .setSource(ex.source()));
                }
                responseObserver.onNext(result.build());
            }

            @Override
            public void onError(Throwable t) {
                log.warn("Flux de commandes interrompu par le client : {}", Status.fromThrowable(t));
            }

            @Override
            public void onCompleted() {
                responseObserver.onCompleted();
            }
        };
    }
}
