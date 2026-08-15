package shop.service;

import shop.model.Order;
import shop.model.OrderStatus;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

public final class StateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED.put(OrderStatus.PLACED, Set.of(OrderStatus.PAYMENT_PENDING, OrderStatus.CANCELLED));
        ALLOWED.put(OrderStatus.PAYMENT_PENDING, Set.of(OrderStatus.PAID, OrderStatus.CANCELLED));
        ALLOWED.put(OrderStatus.PAID, Set.of(OrderStatus.SHIPPED, OrderStatus.CANCELLED));
        ALLOWED.put(OrderStatus.SHIPPED, Set.of(OrderStatus.DELIVERED));
        ALLOWED.put(OrderStatus.DELIVERED, Set.of());
        ALLOWED.put(OrderStatus.CANCELLED, Set.of());
    }

    private StateMachine() {
    }

    public static boolean canTransition(OrderStatus from, OrderStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void transition(Order order, OrderStatus target) {
        OrderStatus from = order.getStatus();
        if (!canTransition(from, target)) {
            throw new IllegalTransitionException("invalid transition " + from + " -> " + target);
        }
        order.setStatus(target);
    }
}
