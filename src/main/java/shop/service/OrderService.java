package shop.service;

import shop.events.EventBus;
import shop.events.EventType;
import shop.model.Order;
import shop.model.OrderItem;
import shop.model.Product;
import shop.store.OrderStore;
import shop.store.Outbox;
import shop.store.ProductStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class OrderService {

    public record RequestItem(long productId, int qty) {
    }

    public record PlaceResult(boolean ok, Order order, String reason, ReserveResult.Kind failureKind) {

        public static PlaceResult ok(Order order) {
            return new PlaceResult(true, order, null, null);
        }

        public static PlaceResult rejected(String reason, ReserveResult.Kind kind) {
            return new PlaceResult(false, null, reason, kind);
        }
    }

    private final ProductStore products;
    private final OrderStore orders;
    private final StockManager stock;
    private final Outbox outbox;
    private final Tx tx;

    public OrderService(ProductStore products, OrderStore orders, StockManager stock, Outbox outbox, Tx tx) {
        this.products = products;
        this.orders = orders;
        this.stock = stock;
        this.outbox = outbox;
        this.tx = tx;
    }

    public PlaceResult placeOrder(String customerId, List<RequestItem> requested) {
        List<OrderItem> items = new ArrayList<>();
        Map<Long, Integer> reserved = new LinkedHashMap<>();
        try {
            for (RequestItem req : requested) {
                Product product = products.get(req.productId());
                if (product == null) {
                    rollback(reserved);
                    return PlaceResult.rejected("product " + req.productId() + " does not exist", ReserveResult.Kind.NOT_FOUND);
                }
                ReserveResult rr = stock.tryReserve(req.productId(), req.qty());
                if (rr.getKind() != ReserveResult.Kind.OK) {
                    rollback(reserved);
                    return PlaceResult.rejected(rr.getMessage(), rr.getKind());
                }
                reserved.merge(req.productId(), req.qty(), Integer::sum);
                items.add(new OrderItem(req.productId(), product.getName(), req.qty(), product.getPriceCents()));
            }
            synchronized (tx.mutex) {
                long orderId = orders.nextId();
                int totalCents = items.stream().mapToInt(OrderItem::getLineTotalCents).sum();
                Order order = new Order(orderId, customerId, items, totalCents);
                orders.add(order);
                outbox.append(EventType.ORDER_PLACED, EventBus.TOPIC_ORDERS, orderId, payload(order));
                return PlaceResult.ok(order);
            }
        } catch (RuntimeException e) {
            rollback(reserved);
            throw e;
        }
    }

    public PlaceResult placeOrderWithRetry(String customerId, List<RequestItem> requested, int maxAttempts) {
        int attempts = 0;
        while (true) {
            attempts++;
            PlaceResult result = placeOrder(customerId, requested);
            if (result.ok() || result.failureKind() != ReserveResult.Kind.VERSION_CONFLICT) {
                return result;
            }
            if (attempts >= maxAttempts) {
                return result;
            }
        }
    }

    public void transition(long orderId, shop.model.OrderStatus target) {
        synchronized (tx.mutex) {
            Order order = orders.get(orderId);
            if (order == null) {
                throw new IllegalArgumentException("order " + orderId + " does not exist");
            }
            StateMachine.transition(order, target);
            EventType type = switch (target) {
                case SHIPPED -> EventType.ORDER_SHIPPED;
                case DELIVERED -> EventType.ORDER_DELIVERED;
                default -> throw new IllegalTransitionException("manual transition to " + target + " is not supported");
            };
            outbox.append(type, EventBus.TOPIC_ORDERS, orderId, payload(order));
        }
    }

    public void cancel(long orderId, String reason) {
        synchronized (tx.mutex) {
            Order order = orders.get(orderId);
            if (order == null) {
                throw new IllegalArgumentException("order " + orderId + " does not exist");
            }
            if (order.getStatus() == shop.model.OrderStatus.CANCELLED) {
                return;
            }
            StateMachine.transition(order, shop.model.OrderStatus.CANCELLED);
            for (OrderItem item : order.getItems()) {
                stock.release(item.getProductId(), item.getQty());
            }
            outbox.append(EventType.ORDER_CANCELLED, EventBus.TOPIC_ORDERS, orderId, payload(order));
            outbox.append(EventType.STOCK_RELEASED, EventBus.TOPIC_ORDERS, orderId, payload(order));
        }
    }

    public Order get(long orderId) {
        return orders.get(orderId);
    }

    public List<Order> all() {
        return orders.all();
    }

    public long countByStatus(shop.model.OrderStatus status) {
        return orders.all().stream().filter(o -> o.getStatus() == status).count();
    }

    private void rollback(Map<Long, Integer> reserved) {
        for (Map.Entry<Long, Integer> e : reserved.entrySet()) {
            stock.release(e.getKey(), e.getValue());
        }
    }

    public static String payload(Order order) {
        return "order=" + order.getId() + " customer=" + order.getCustomerId()
                + " total=" + order.getTotalCents() + " status=" + order.getStatus();
    }
}
