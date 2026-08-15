package shop.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import shop.app.ShopContext;
import shop.events.EventBus;
import shop.events.EventType;
import shop.events.ShopEvent;
import shop.model.Order;
import shop.model.OrderItem;
import shop.model.OrderStatus;
import shop.model.Payment;
import shop.model.Product;
import shop.service.IllegalTransitionException;
import shop.service.OrderService;
import shop.store.Outbox.OutboxRow;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

public final class ApiServer {

    private final ShopContext ctx;
    private final HttpServer server;

    public ApiServer(ShopContext ctx, int port) throws IOException {
        this.ctx = ctx;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newFixedThreadPool(8));
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    @SuppressWarnings("unchecked")
    private void handle(HttpExchange ex) throws IOException {
        try {
            if ("OPTIONS".equals(ex.getRequestMethod())) {
                respond(ex, 204, null);
                return;
            }
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if ("GET".equals(method) && path.equals("/api/products")) {
                respond(ex, 200, productsJson());
            } else if ("GET".equals(method) && path.equals("/api/orders")) {
                respond(ex, 200, ordersJson());
            } else if ("GET".equals(method) && path.equals("/api/payments")) {
                respond(ex, 200, paymentsJson());
            } else if ("GET".equals(method) && path.equals("/api/events")) {
                respond(ex, 200, eventsJson());
            } else if ("GET".equals(method) && path.equals("/api/outbox")) {
                respond(ex, 200, outboxJson());
            } else if ("GET".equals(method) && path.equals("/api/stats")) {
                respond(ex, 200, statsJson());
            } else if ("POST".equals(method) && path.equals("/api/orders")) {
                Map<String, Object> body = body(ex);
                String customerId = String.valueOf(body.get("customerId"));
                List<Object> rawItems = (List<Object>) body.get("items");
                List<OrderService.RequestItem> items = new ArrayList<>();
                for (Object o : rawItems) {
                    Map<String, Object> m = (Map<String, Object>) o;
                    long productId = ((Number) m.get("productId")).longValue();
                    int qty = ((Number) m.get("qty")).intValue();
                    items.add(new OrderService.RequestItem(productId, qty));
                }
                OrderService.PlaceResult r = ctx.orderService.placeOrderWithRetry(customerId, items, 10);
                if (r.ok()) {
                    respond(ex, 201, orderJson(r.order()));
                } else {
                    respond(ex, 409, Map.of("error", r.reason()));
                }
            } else if ("POST".equals(method) && path.equals("/api/payments")) {
                Map<String, Object> body = body(ex);
                String key = String.valueOf(body.get("key"));
                long orderId = ((Number) body.get("orderId")).longValue();
                shop.service.PaymentService.PaymentResult r = ctx.paymentService.process(key, orderId);
                respond(ex, 200, paymentResultJson(r));
            } else if ("POST".equals(method) && path.equals("/api/outbox/publish")) {
                int published = ctx.publisher.publishPending();
                respond(ex, 200, Map.of("published", published));
            } else if ("POST".equals(method) && path.equals("/api/failpoints")) {
                Map<String, Object> body = body(ex);
                if (body.containsKey("failPublish")) {
                    ctx.publisher.setFailPublish(Boolean.TRUE.equals(body.get("failPublish")));
                }
                if (body.containsKey("failCharges")) {
                    ctx.paymentService.setFailCharges(Boolean.TRUE.equals(body.get("failCharges")));
                }
                respond(ex, 200, Map.of("failPublish", ctx.publisher.isFailPublish()));
            } else if ("POST".equals(method) && path.equals("/api/reset")) {
                ctx.reset();
                respond(ex, 200, Map.of("ok", true));
            } else if ("POST".equals(method) && path.startsWith("/api/orders/")) {
                String[] parts = path.split("/");
                if (parts.length == 5 && "transition".equals(parts[4])) {
                    Map<String, Object> body = body(ex);
                    long id = Long.parseLong(parts[3]);
                    OrderStatus target = OrderStatus.valueOf(String.valueOf(body.get("target")));
                    ctx.orderService.transition(id, target);
                    respond(ex, 200, orderJson(ctx.orderService.get(id)));
                } else if (parts.length == 5 && "cancel".equals(parts[4])) {
                    Map<String, Object> body = body(ex);
                    long id = Long.parseLong(parts[3]);
                    ctx.orderService.cancel(id, String.valueOf(body.get("reason")));
                    respond(ex, 200, orderJson(ctx.orderService.get(id)));
                } else {
                    respond(ex, 404, Map.of("error", "not found"));
                }
            } else {
                respond(ex, 404, Map.of("error", "not found"));
            }
        } catch (IllegalTransitionException e) {
            respond(ex, 422, Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            respond(ex, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            respond(ex, 500, Map.of("error", String.valueOf(e)));
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> body(HttpExchange ex) throws IOException {
        String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        return (Map<String, Object>) Json.parse(raw);
    }

    private List<Object> productsJson() {
        List<Object> list = new ArrayList<>();
        for (Product p : ctx.products.all()) {
            list.add(Map.of(
                    "id", p.getId(),
                    "name", p.getName(),
                    "priceCents", p.getPriceCents(),
                    "stock", p.getStock(),
                    "version", p.getVersion()));
        }
        return list;
    }

    private List<Object> ordersJson() {
        List<Object> list = new ArrayList<>();
        for (Order o : ctx.orders.all()) {
            list.add(orderJson(o));
        }
        return list;
    }

    private Map<String, Object> orderJson(Order o) {
        List<Object> items = new ArrayList<>();
        for (OrderItem it : o.getItems()) {
            items.add(Map.of(
                    "productId", it.getProductId(),
                    "productName", it.getProductName(),
                    "qty", it.getQty(),
                    "unitPriceCents", it.getUnitPriceCents(),
                    "lineTotalCents", it.getLineTotalCents()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("customerId", o.getCustomerId());
        m.put("status", o.getStatus().name());
        m.put("totalCents", o.getTotalCents());
        m.put("createdAt", o.getCreatedAt());
        m.put("updatedAt", o.getUpdatedAt());
        m.put("items", items);
        return m;
    }

    private List<Object> paymentsJson() {
        List<Object> list = new ArrayList<>();
        for (Payment p : ctx.payments.all()) {
            list.add(paymentJson(p));
        }
        return list;
    }

    private Map<String, Object> paymentJson(Payment p) {
        return Map.of(
                "id", p.getId(),
                "idempotencyKey", p.getIdempotencyKey(),
                "orderId", p.getOrderId(),
                "amountCents", p.getAmountCents(),
                "status", p.getStatus().name(),
                "attempts", p.getAttempts(),
                "createdAt", p.getCreatedAt());
    }

    private Map<String, Object> paymentResultJson(shop.service.PaymentService.PaymentResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("replayed", r.replayed());
        if (r.payment() != null) {
            m.put("payment", paymentJson(r.payment()));
        }
        return m;
    }

    private List<Object> eventsJson() {
        List<Object> list = new ArrayList<>();
        for (ShopEvent e : ctx.bus.recentEvents()) {
            list.add(Map.of(
                    "type", e.getType().name(),
                    "orderId", e.getOrderId(),
                    "topic", e.getTopic(),
                    "payload", e.getPayload(),
                    "publishedAt", e.getPublishedAt()));
        }
        return list;
    }

    private Map<String, Object> outboxJson() {
        List<Object> rows = new ArrayList<>();
        for (OutboxRow r : ctx.outbox.all()) {
            rows.add(Map.of(
                    "id", r.getId(),
                    "eventType", r.getEventType().name(),
                    "orderId", r.getOrderId(),
                    "payload", r.getPayload(),
                    "status", r.getStatus().name()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", ctx.outbox.total());
        m.put("pending", ctx.outbox.pendingCount());
        m.put("rows", rows);
        return m;
    }

    private Map<String, Object> statsJson() {
        long paid = ctx.orders.all().stream().filter(o -> o.getStatus() == OrderStatus.PAID).count();
        long shipped = ctx.orders.all().stream().filter(o -> o.getStatus() == OrderStatus.SHIPPED).count();
        long delivered = ctx.orders.all().stream().filter(o -> o.getStatus() == OrderStatus.DELIVERED).count();
        long cancelled = ctx.orders.all().stream().filter(o -> o.getStatus() == OrderStatus.CANCELLED).count();
        long revenue = ctx.payments.all().stream()
                .filter(p -> p.getStatus() == shop.model.PaymentStatus.SUCCEEDED)
                .mapToLong(Payment::getAmountCents).sum();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("products", ctx.products.size());
        m.put("orders", ctx.orders.size());
        m.put("paid", paid);
        m.put("shipped", shipped);
        m.put("delivered", delivered);
        m.put("cancelled", cancelled);
        m.put("payments", ctx.payments.size());
        m.put("charges", ctx.paymentService.chargeCount());
        m.put("revenueCents", revenue);
        m.put("emailsSent", ctx.notifications.getEmailsSent());
        m.put("outboxTotal", ctx.outbox.total());
        m.put("outboxPending", ctx.outbox.pendingCount());
        return m;
    }

    private void respond(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = body == null ? new byte[0] : Json.stringify(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
