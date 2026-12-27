import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Simulator script (G2): creates 200 orders and 100 moving riders against a running Tomato Live server.
 * Usage: java scripts/Simulator.java http://localhost:8080
 */
public class Simulator {
    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";

    public static void main(String[] args) throws Exception {
        String baseUrl = args.length > 0 ? args[0] : "http://localhost:8080";
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        System.out.println("Seeding 100 riders, 10 restaurants, 50 customers at " + baseUrl);
        HttpResponse<String> evalRes = post(client, baseUrl + "/api/eval/actors", null,
                "{\"riders\":100,\"restaurants\":10,\"customers\":50,\"near\":{\"lat\":12.9716,\"lng\":77.5946},\"rider_capacity\":2}",
                null);
        if (evalRes.statusCode() != 200) {
            throw new RuntimeException("Eval seed failed: " + evalRes.statusCode() + " " + evalRes.body());
        }

        List<String> riderIds = extractAll(evalRes.body(), "\"id\":\"([^\"]+)\",\"token\":\"([^\"]+)\",\"capacity\"", 1);
        List<String> riderTokens = extractAll(evalRes.body(), "\"id\":\"([^\"]+)\",\"token\":\"([^\"]+)\",\"capacity\"", 2);
        String restSection = evalRes.body().split("\"restaurants\":")[1].split("\"customers\":")[0];
        String custSection = evalRes.body().split("\"customers\":")[1];

        List<String> restIds = extractAll(restSection, "\"id\":\"([^\"]+)\",\"token\":\"([^\"]+)\"", 1);
        List<String> restTokens = extractAll(restSection, "\"id\":\"([^\"]+)\",\"token\":\"([^\"]+)\"", 2);
        List<String> custTokens = extractAll(custSection, "\"id\":\"([^\"]+)\",\"token\":\"([^\"]+)\"", 2);

        System.out.println("Seeded riders=" + riderIds.size() + " restaurants=" + restIds.size() + " customers=" + custTokens.size());

        // Start 100 moving riders pinging every 5s
        ScheduledExecutorService riderPool = Executors.newScheduledThreadPool(16);
        for (int i = 0; i < riderIds.size(); i++) {
            final int idx = i;
            riderPool.scheduleAtFixedRate(() -> {
                try {
                    double lat = 12.9716 + ThreadLocalRandom.current().nextDouble(-0.01, 0.01);
                    double lng = 77.5946 + ThreadLocalRandom.current().nextDouble(-0.01, 0.01);
                    post(client, baseUrl + "/api/riders/" + riderIds.get(idx) + "/location",
                            riderTokens.get(idx), "{\"lat\":" + lat + ",\"lng\":" + lng + "}", null);
                } catch (Exception ignored) {
                }
            }, 0, 5, TimeUnit.SECONDS);
        }

        // Create 200 orders, pay via webhook, mark READY
        ExecutorService orderPool = Executors.newFixedThreadPool(20);
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            final int idx = i;
            tasks.add(CompletableFuture.runAsync(() -> {
                try {
                    String cTok = custTokens.get(idx % custTokens.size());
                    String rId = restIds.get(idx % restIds.size());
                    String rTok = restTokens.get(idx % restTokens.size());
                    HttpResponse<String> orderRes = post(client, baseUrl + "/api/orders", cTok,
                            "{\"restaurant_id\":\"" + rId + "\",\"total\":299.00}",
                            "sim-order-" + idx + "-" + UUID.randomUUID());
                    if (orderRes.statusCode() != 201) return;

                    Matcher m = Pattern.compile("\"id\":\"([^\"]+)\"").matcher(orderRes.body());
                    if (!m.find()) return;
                    String orderId = m.group(1);

                    long ts = Instant.now().getEpochSecond();
                    String whBody = "{\"id\":\"evt_sim_" + idx + "_" + UUID.randomUUID() + "\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"" + orderId + "\",\"amount\":299.00}}";
                    String sig = sign(ts, whBody);
                    HttpRequest whReq = HttpRequest.newBuilder()
                            .uri(URI.create(baseUrl + "/api/payments/webhook"))
                            .header("Content-Type", "application/json")
                            .header("X-Signature", "t=" + ts + ",v1=" + sig)
                            .POST(HttpRequest.BodyPublishers.ofString(whBody))
                            .build();
                    client.send(whReq, HttpResponse.BodyHandlers.ofString());

                    post(client, baseUrl + "/api/orders/" + orderId + "/status", rTok, "{\"status\":\"READY\"}", null);
                } catch (Exception ignored) {
                }
            }, orderPool));
        }

        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
        System.out.println("Submitted 200 orders and marked READY. Polling rider offers for 10 seconds...");
        Thread.sleep(10_000);
        orderPool.shutdownNow();
        riderPool.shutdownNow();
        System.out.println("Simulation complete.");
    }

    private static HttpResponse<String> post(HttpClient client, String url, String token, String body, String idemKey) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (idemKey != null) b.header("Idempotency-Key", idemKey);
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> extractAll(String input, String regex, int group) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(input);
        while (m.find()) out.add(m.group(group));
        return out;
    }

    private static String sign(long ts, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((ts + "." + body).getBytes(StandardCharsets.UTF_8)));
    }
}
