package shop.model;

public final class Product {

    private final long id;
    private final String name;
    private final int priceCents;
    private volatile int stock;
    private volatile long version;

    public Product(long id, String name, int priceCents, int stock) {
        this.id = id;
        this.name = name;
        this.priceCents = priceCents;
        this.stock = stock;
        this.version = 0L;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getPriceCents() {
        return priceCents;
    }

    public int getStock() {
        return stock;
    }

    public long getVersion() {
        return version;
    }

    public void setStock(int stock) {
        this.stock = stock;
    }

    public void bumpVersion() {
        this.version++;
    }
}
