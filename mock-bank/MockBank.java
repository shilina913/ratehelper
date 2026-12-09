import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class MockBank {
    private static final List<String> TYPES = List.of("SPOT_BUY", "SPOT_SELL", "CASH_BUY", "CASH_SELL");
    private static final Map<String, List<String>> PRICES = Map.of(
            "USD", List.of("704.30", "708.26", "699.85", "710.40"),
            "EUR", List.of("754.20", "760.60", "748.15", "765.20"),
            "JPY", List.of("4.61", "4.68", "4.51", "4.72"),
            "HKD", List.of("90.49", "91.20", "89.90", "91.60"));
    private static final AtomicInteger REQUESTS = new AtomicInteger();
    private static final String PREVIOUS_PUBLICATION = Instant.now().minusSeconds(3600).toString();

    public static void main(String[] args) throws IOException {
        int port = args.length == 0 ? 9000 : Integer.parseInt(args[0]);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", MockBank::handle);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        server.start();
        System.out.println("模拟银行已启动 http://127.0.0.1:" + port + "/quotes");
        System.out.println("报价计价单位均为每 100 外币。按 Ctrl+C 停止。");
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.getResponseHeaders().set("Allow", "GET");
                send(exchange, 405, "{\"error\":\"Only GET is supported\"}");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/requests")) {
                send(exchange, 200, "{\"quoteRequests\":" + REQUESTS.get() + "}");
                return;
            }
            if (!List.of("/quotes", "/stale", "/missing", "/timeout", "/unavailable").contains(path)) {
                send(exchange, 404, "{\"error\":\"Unknown endpoint\"}");
                return;
            }
            int count = REQUESTS.incrementAndGet();
            System.out.println("#" + count + " GET " + exchange.getRequestURI());
            Map<String, String> query = new java.util.HashMap<>();
            String raw = exchange.getRequestURI().getRawQuery();
            if (raw != null) {
                try {
                    for (String field : raw.split("&")) {
                        String[] parts = field.split("=", 2);
                        String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                        String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                        if (query.putIfAbsent(key, value) != null) throw new IllegalArgumentException();
                    }
                } catch (IllegalArgumentException failure) {
                    send(exchange, 400, "{\"error\":\"Invalid or duplicate query parameter\"}");
                    return;
                }
            }
            if (!query.keySet().equals(java.util.Set.of("baseCurrency", "quoteCurrency", "rateType"))) {
                send(exchange, 400, "{\"error\":\"Required parameters are baseCurrency, quoteCurrency, rateType\"}");
                return;
            }
            String currency = query.get("baseCurrency");
            String type = query.get("rateType");
            if (!PRICES.containsKey(currency) || !"CNY".equals(query.get("quoteCurrency")) || !TYPES.contains(type)) {
                send(exchange, 400, "{\"error\":\"Unsupported currency pair or rate type\"}");
                return;
            }
            if (path.equals("/timeout")) {
                try { Thread.sleep(35000); } catch (InterruptedException failure) { Thread.currentThread().interrupt(); return; }
            }
            if (path.equals("/unavailable")) {
                send(exchange, 503, "{\"error\":\"Mock bank unavailable\"}");
                return;
            }
            if (path.equals("/missing")) {
                send(exchange, 200, "{\"status\":\"missing\"}");
                return;
            }
            boolean stale = path.equals("/stale");
            send(exchange, 200, """
                    {"status":"%s","baseCurrency":"%s","quoteCurrency":"CNY","rateType":"%s",
                     "price":"%s","unit":100,"publishedAt":"%s","source":"模拟银行挂牌价服务"}
                    """.formatted(stale ? "stale" : "ok", currency, type,
                    PRICES.get(currency).get(TYPES.indexOf(type)), stale ? PREVIOUS_PUBLICATION : Instant.now()));
        } catch (IOException failure) {
            // A trial may time out and close its connection before the delayed reply.
            System.out.println("客户端已断开连接。");
        }
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
