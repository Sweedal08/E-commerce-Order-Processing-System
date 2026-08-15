package shop.store;

import shop.model.Payment;

import java.util.concurrent.ConcurrentHashMap;

public final class IdempotencyStore {

    private final ConcurrentHashMap<String, Payment> byKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();

    public void put(String key, Payment payment) {
        byKey.put(key, payment);
    }

    public Payment get(String key) {
        return byKey.get(key);
    }

    public boolean has(String key) {
        return byKey.containsKey(key);
    }

    public void noteAttempt(String key) {
        Payment p = byKey.get(key);
        if (p != null) {
            p.noteAttempt();
        }
    }

    public Object lockFor(String key) {
        return keyLocks.computeIfAbsent(key, k -> new Object());
    }

    public int size() {
        return byKey.size();
    }
}
