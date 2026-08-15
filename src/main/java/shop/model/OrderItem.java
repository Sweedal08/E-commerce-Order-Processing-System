package shop.model;

public final class OrderItem {

    private final long productId;
    private final String productName;
    private final int qty;
    private final int unitPriceCents;

    public OrderItem(long productId, String productName, int qty, int unitPriceCents) {
        this.productId = productId;
        this.productName = productName;
        this.qty = qty;
        this.unitPriceCents = unitPriceCents;
    }

    public long getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public int getQty() {
        return qty;
    }

    public int getUnitPriceCents() {
        return unitPriceCents;
    }

    public int getLineTotalCents() {
        return qty * unitPriceCents;
    }
}
