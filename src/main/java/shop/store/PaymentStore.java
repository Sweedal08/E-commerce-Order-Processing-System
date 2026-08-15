package shop.store;

import shop.model.Payment;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class PaymentStore {

    private final ConcurrentHashMap<Long, Payment> payments = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public long nextId() {
        return nextId.getAndIncrement();
    }

    public void add(Payment payment) {
        payments.put(payment.getId(), payment);
    }

    public Payment get(long id) {
        return payments.get(id);
    }

    public List<Payment> all() {
        return payments.values().stream().sorted(Comparator.comparingLong(Payment::getId)).toList();
    }

    public long size() {
        return payments.size();
    }
}
