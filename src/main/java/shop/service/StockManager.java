package shop.service;

import shop.model.Product;
import shop.store.ProductStore;

import java.util.concurrent.locks.LockSupport;

public final class StockManager {

    private final ProductStore products;
    private final long contentionDelayNanos;

    public StockManager(ProductStore products, long contentionDelayNanos) {
        this.products = products;
        this.contentionDelayNanos = contentionDelayNanos;
    }

    public ReserveResult tryReserve(long productId, int qty) {
        Product product = products.get(productId);
        if (product == null) {
            return ReserveResult.notFound(productId);
        }
        long expectedVersion = product.getVersion();
        if (contentionDelayNanos > 0) {
            LockSupport.parkNanos(contentionDelayNanos);
        }
        synchronized (products.lockOf(productId)) {
            if (product.getVersion() != expectedVersion) {
                return ReserveResult.versionConflict(productId);
            }
            if (product.getStock() < qty) {
                return ReserveResult.outOfStock(productId);
            }
            product.setStock(product.getStock() - qty);
            product.bumpVersion();
            return ReserveResult.ok();
        }
    }

    public void release(long productId, int qty) {
        Product product = products.get(productId);
        if (product == null) {
            return;
        }
        synchronized (products.lockOf(productId)) {
            product.setStock(product.getStock() + qty);
            product.bumpVersion();
        }
    }

    public int stockOf(long productId) {
        Product product = products.get(productId);
        return product == null ? 0 : product.getStock();
    }
}
