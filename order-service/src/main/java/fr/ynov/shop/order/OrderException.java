package fr.ynov.shop.order;

import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

public class OrderException extends RuntimeException {

    public static final String ORDER_SERVICE = "order-service";
    public static final String CATALOG_SERVICE = "catalog-service";
    public static final String INVENTORY_SERVICE = "inventory-service";

    public static final Metadata.Key<String> ERROR_SOURCE_KEY =
            Metadata.Key.of("x-error-source", Metadata.ASCII_STRING_MARSHALLER);

    private final Status.Code code;
    private final String source;

    public OrderException(Status.Code code, String source, String message) {
        super(message);
        this.code = code;
        this.source = source;
    }

    public static OrderException invalid(String message) {
        return new OrderException(Status.Code.INVALID_ARGUMENT, ORDER_SERVICE, message);
    }

    public static OrderException notFound(String message) {
        return new OrderException(Status.Code.NOT_FOUND, ORDER_SERVICE, message);
    }

    public static OrderException fromRemote(String source, StatusRuntimeException ex) {
        Status status = ex.getStatus();
        String description = status.getDescription() != null ? status.getDescription() : status.getCode().name();
        return new OrderException(status.getCode(), source, description);
    }

    public Status.Code code() {
        return code;
    }

    public String source() {
        return source;
    }

    public StatusRuntimeException toStatusException() {
        Metadata trailers = new Metadata();
        trailers.put(ERROR_SOURCE_KEY, source);
        return Status.fromCode(code)
                .withDescription("[" + source + "] " + getMessage())
                .asRuntimeException(trailers);
    }
}
