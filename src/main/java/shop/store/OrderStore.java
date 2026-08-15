package shop.store;

import shop.model.Order;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class OrderStore {

    private final ConcurrentHashMap<Long, Order> orders = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public long nextId() {
        return nextId.getAndIncrement();
    }

    public void add(Order order) {
        orders.put(order.getId(), order);
    }

    public Order get(long id) {
        return orders.get(id);
    }

    public List<Order> all() {
        return orders.values().stream().sorted(Comparator.comparingLong(Order::getId)).toList();
    }

    public int size() {
        return orders.size();
    }
}
