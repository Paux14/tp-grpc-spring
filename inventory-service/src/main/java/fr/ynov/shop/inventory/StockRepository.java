package fr.ynov.shop.inventory;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Repository;

@Repository
public class StockRepository {

    public record Reservation(String id, String sku, int quantity, int remaining) {
    }

    private final Map<String, Integer> stock = new ConcurrentHashMap<>();
    private final Map<String, Reservation> reservations = new ConcurrentHashMap<>();

    public StockRepository() {
        stock.put("BOOK-001", 10);
        stock.put("BOOK-002", 3);
        stock.put("ELEC-001", 5);
        stock.put("ELEC-002", 0);
        stock.put("CLOT-001", 20);
    }

    public int quantityOf(String sku) {
        return stock.getOrDefault(sku, 0);
    }

    public Reservation reserve(String sku, int quantity) {
        int[] remaining = new int[1];
        stock.compute(sku, (key, current) -> {
            int available = current == null ? 0 : current;
            if (available < quantity) {
                throw new InsufficientStockException(sku, quantity, available);
            }
            remaining[0] = available - quantity;
            return remaining[0];
        });
        Reservation reservation = new Reservation(UUID.randomUUID().toString(), sku, quantity, remaining[0]);
        reservations.put(reservation.id(), reservation);
        return reservation;
    }

    public Optional<Integer> release(String reservationId) {
        Reservation reservation = reservations.remove(reservationId);
        if (reservation == null) {
            return Optional.empty();
        }
        return Optional.of(add(reservation.sku(), reservation.quantity()));
    }

    public int add(String sku, int quantity) {
        return stock.merge(sku, quantity, Integer::sum);
    }
}
