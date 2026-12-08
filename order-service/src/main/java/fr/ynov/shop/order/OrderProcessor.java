package fr.ynov.shop.order;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.google.protobuf.Timestamp;
import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.Product;
import fr.ynov.shop.common.v1.Money;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseRequest;
import fr.ynov.shop.inventory.v1.ReserveRequest;
import fr.ynov.shop.inventory.v1.ReserveResponse;
import fr.ynov.shop.order.v1.CreateOrderRequest;
import fr.ynov.shop.order.v1.Order;
import fr.ynov.shop.order.v1.OrderLine;
import fr.ynov.shop.order.v1.OrderLineRequest;
import fr.ynov.shop.order.v1.OrderStatus;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class OrderProcessor {

    private static final Logger log = LoggerFactory.getLogger(OrderProcessor.class);

    private final CatalogServiceGrpc.CatalogServiceBlockingStub catalog;
    private final InventoryServiceGrpc.InventoryServiceBlockingStub inventory;
    private final OrderRepository repository;
    private final OrderProperties properties;
    private final Clock clock = Clock.systemUTC();

    public OrderProcessor(CatalogServiceGrpc.CatalogServiceBlockingStub catalog,
            InventoryServiceGrpc.InventoryServiceBlockingStub inventory, OrderRepository repository,
            OrderProperties properties) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.repository = repository;
        this.properties = properties;
    }

    public Order create(CreateOrderRequest request) {
        validate(request);
        List<Product> products = fetchProducts(request.getLinesList());
        List<ReserveResponse> reservations = reserveAll(request.getLinesList());

        Order.Builder order = Order.newBuilder()
                .setOrderId(UUID.randomUUID().toString())
                .setCustomerId(request.getCustomerId().trim())
                .setStatus(OrderStatus.ORDER_STATUS_CONFIRMED)
                .setCreatedAt(now());
        long totalCents = 0;
        String currency = "EUR";
        for (int i = 0; i < request.getLinesCount(); i++) {
            OrderLineRequest line = request.getLines(i);
            Product product = products.get(i);
            Money unitPrice = product.getPrice();
            long lineTotalCents = Math.multiplyExact(unitPrice.getAmountCents(), (long) line.getQuantity());
            totalCents = Math.addExact(totalCents, lineTotalCents);
            currency = unitPrice.getCurrencyCode();
            order.addLines(OrderLine.newBuilder()
                    .setSku(product.getSku())
                    .setProductName(product.getName())
                    .setQuantity(line.getQuantity())
                    .setUnitPrice(unitPrice)
                    .setLineTotal(money(currency, lineTotalCents))
                    .setReservationId(reservations.get(i).getReservationId()));
        }
        order.setTotal(money(currency, totalCents));
        return repository.save(order.build());
    }

    public Order get(String orderId) {
        return repository.findById(orderId.trim())
                .orElseThrow(() -> OrderException.notFound("Commande inconnue : " + orderId));
    }

    private void validate(CreateOrderRequest request) {
        if (request.getCustomerId().isBlank()) {
            throw OrderException.invalid("Le client est obligatoire");
        }
        if (request.getLinesCount() == 0) {
            throw OrderException.invalid("Une commande doit contenir au moins une ligne");
        }
        for (OrderLineRequest line : request.getLinesList()) {
            if (line.getSku().isBlank() || line.getQuantity() <= 0) {
                throw OrderException.invalid("Ligne invalide : '" + line.getSku() + "' x " + line.getQuantity());
            }
        }
    }

    private List<Product> fetchProducts(List<OrderLineRequest> lines) {
        List<Product> products = new ArrayList<>(lines.size());
        for (OrderLineRequest line : lines) {
            try {
                products.add(catalogWithDeadline()
                        .getProduct(GetProductRequest.newBuilder().setSku(line.getSku().trim()).build()));
            }
            catch (StatusRuntimeException ex) {
                throw OrderException.fromRemote(OrderException.CATALOG_SERVICE, ex);
            }
        }
        return products;
    }

    private List<ReserveResponse> reserveAll(List<OrderLineRequest> lines) {
        List<ReserveResponse> reservations = new ArrayList<>(lines.size());
        for (OrderLineRequest line : lines) {
            try {
                reservations.add(inventoryWithDeadline().reserve(ReserveRequest.newBuilder()
                        .setSku(line.getSku().trim())
                        .setQuantity(line.getQuantity())
                        .build()));
            }
            catch (StatusRuntimeException ex) {
                releaseAll(reservations);
                throw OrderException.fromRemote(OrderException.INVENTORY_SERVICE, ex);
            }
        }
        return reservations;
    }

    private void releaseAll(List<ReserveResponse> reservations) {
        for (ReserveResponse reservation : reservations) {
            try {
                inventoryWithDeadline().release(
                        ReleaseRequest.newBuilder().setReservationId(reservation.getReservationId()).build());
            }
            catch (StatusRuntimeException ex) {
                log.error("Impossible de libérer la réservation {} ({})", reservation.getReservationId(),
                        ex.getStatus());
            }
        }
    }

    private CatalogServiceGrpc.CatalogServiceBlockingStub catalogWithDeadline() {
        return catalog.withDeadlineAfter(properties.remoteCallTimeout().toMillis(), TimeUnit.MILLISECONDS);
    }

    private InventoryServiceGrpc.InventoryServiceBlockingStub inventoryWithDeadline() {
        return inventory.withDeadlineAfter(properties.remoteCallTimeout().toMillis(), TimeUnit.MILLISECONDS);
    }

    private Timestamp now() {
        Instant instant = clock.instant();
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }

    private static Money money(String currency, long cents) {
        return Money.newBuilder().setCurrencyCode(currency).setAmountCents(cents).build();
    }
}
