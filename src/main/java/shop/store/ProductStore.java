package shop.store;

import shop.model.Product;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class ProductStore {

    private final ConcurrentHashMap<Long, Product> products = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();

    public void add(Product product) {
        products.put(product.getId(), product);
        locks.putIfAbsent(product.getId(), new Object());
    }

    public Product get(long id) {
        return products.get(id);
    }

    public Object lockOf(long id) {
        return locks.computeIfAbsent(id, k -> new Object());
    }

    public List<Product> all() {
        return products.values().stream().sorted(Comparator.comparingLong(Product::getId)).toList();
    }

    public int size() {
        return products.size();
    }
}
