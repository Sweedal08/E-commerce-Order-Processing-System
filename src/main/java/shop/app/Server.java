package shop.app;

import shop.http.ApiServer;

import java.io.IOException;

public final class Server {

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8090;
        ShopContext ctx = new ShopContext(0);
        ctx.seed();
        ApiServer server = new ApiServer(ctx, port);
        server.start();
        System.out.println("E-commerce order API listening on http://localhost:" + port);
        System.out.println("  GET  /api/products  /api/orders  /api/payments  /api/events  /api/outbox  /api/stats");
        System.out.println("  POST /api/orders  {customerId, items:[{productId, qty}]}");
        System.out.println("  POST /api/payments  {key, orderId}");
        System.out.println("  POST /api/orders/{id}/transition  {target}   POST /api/orders/{id}/cancel");
        System.out.println("  POST /api/outbox/publish  POST /api/failpoints  POST /api/reset");
    }
}
