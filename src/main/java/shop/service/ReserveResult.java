package shop.service;

public final class ReserveResult {

    public enum Kind {
        OK,
        OUT_OF_STOCK,
        VERSION_CONFLICT,
        NOT_FOUND
    }

    private final Kind kind;
    private final String message;

    private ReserveResult(Kind kind, String message) {
        this.kind = kind;
        this.message = message;
    }

    public static ReserveResult ok() {
        return new ReserveResult(Kind.OK, null);
    }

    public static ReserveResult outOfStock(long productId) {
        return new ReserveResult(Kind.OUT_OF_STOCK, "product " + productId + " is out of stock");
    }

    public static ReserveResult versionConflict(long productId) {
        return new ReserveResult(Kind.VERSION_CONFLICT, "product " + productId + " was modified by someone else");
    }

    public static ReserveResult notFound(long productId) {
        return new ReserveResult(Kind.NOT_FOUND, "product " + productId + " does not exist");
    }

    public Kind getKind() {
        return kind;
    }

    public String getMessage() {
        return message;
    }
}
