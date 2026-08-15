package shop.model;

public final class Payment {

    private final long id;
    private final String idempotencyKey;
    private final long orderId;
    private final int amountCents;
    private final PaymentStatus status;
    private final long createdAt;
    private volatile int attempts;

    public Payment(long id, String idempotencyKey, long orderId, int amountCents, PaymentStatus status) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
        this.orderId = orderId;
        this.amountCents = amountCents;
        this.status = status;
        this.createdAt = System.currentTimeMillis();
        this.attempts = 1;
    }

    public long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public long getOrderId() {
        return orderId;
    }

    public int getAmountCents() {
        return amountCents;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public void noteAttempt() {
        this.attempts++;
    }
}
