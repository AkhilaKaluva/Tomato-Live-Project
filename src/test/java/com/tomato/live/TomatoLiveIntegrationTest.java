package com.tomato.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.actor.Actor;
import com.tomato.live.actor.ActorRepository;
import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.DispatchOffer;
import com.tomato.live.dispatch.DispatchOfferRepository;
import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.ActorPrincipal;
import com.tomato.live.security.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TomatoLiveIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AppProperties properties;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private DispatchOfferRepository offerRepository;

    @Autowired
    private ActorRepository actorRepository;

    @Autowired
    private RiderLocationStore locationStore;

    @Test
    void fullOrderLifecyclePaymentWebhookAndSupport() throws Exception {
        // 1. Seed actors via eval hook
        MvcResult evalRes = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders": 2, "restaurants": 1, "customers": 1, "near": {"lat": 12.9716, "lng": 77.5946}, "rider_capacity": 2}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode actors = objectMapper.readTree(evalRes.getResponse().getContentAsString());
        String customerToken = actors.get("customers").get(0).get("token").asText();
        String restaurantId = actors.get("restaurants").get(0).get("id").asText();
        String restaurantToken = actors.get("restaurants").get(0).get("token").asText();
        String riderId = actors.get("riders").get(0).get("id").asText();
        String riderToken = actors.get("riders").get(0).get("token").asText();

        // 2. Idempotent order creation
        String orderBody = """
                {"restaurant_id": "%s", "total": 450.00, "delivery_lat": 12.9800, "delivery_lng": 77.6000}
                """.formatted(restaurantId);

        MvcResult create1 = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "idem-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andReturn();

        String orderId = objectMapper.readTree(create1.getResponse().getContentAsString()).get("id").asText();

        // Duplicate Idempotency-Key returns same order
        MvcResult create2 = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "idem-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(objectMapper.readTree(create2.getResponse().getContentAsString()).get("id").asText())
                .isEqualTo(orderId);

        // 3. Illegal transition PLACED -> READY before payment
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "READY"}
                                """))
                .andExpect(status().isConflict());

        // 4. Forged payment webhook rejected
        String webhookBody = """
                {"id":"evt_1","type":"payment.succeeded","data":{"order_id":"%s","amount":450.00}}
                """.formatted(orderId).trim();
        long nowSec = Instant.now().getEpochSecond();

        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowSec + ",v1=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized());

        // 5. Valid payment webhook succeeds and accepts order
        String sig = signWebhook(nowSec, webhookBody, properties.paymentWebhookSecret());
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowSec + ",v1=" + sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processed"));

        // Replay of same event id is idempotent
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowSec + ",v1=" + sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("already_processed"));

        // 6. Restaurant marks order READY -> async dispatch creates offer
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "READY"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        // Wait briefly for async dispatch worker
        String offerId = null;
        String offeredRiderId = riderId;
        String offeredRiderToken = riderToken;
        for (int i = 0; i < 30; i++) {
            for (int r = 0; r < 2; r++) {
                String rId = actors.get("riders").get(r).get("id").asText();
                String rTok = actors.get("riders").get(r).get("token").asText();
                MvcResult offersRes = mockMvc.perform(get("/api/riders/" + rId + "/offers")
                                .header("Authorization", "Bearer " + rTok))
                        .andExpect(status().isOk())
                        .andReturn();
                JsonNode offers = objectMapper.readTree(offersRes.getResponse().getContentAsString()).get("offers");
                if (offers.size() > 0) {
                    offerId = offers.get(0).get("offer_id").asText();
                    offeredRiderId = rId;
                    offeredRiderToken = rTok;
                    break;
                }
            }
            if (offerId != null) break;
            Thread.sleep(100);
        }
        assertThat(offerId).isNotNull();

        // 7. Rider accepts offer
        mockMvc.perform(post("/api/riders/" + offeredRiderId + "/offers/" + offerId + "/accept")
                        .header("Authorization", "Bearer " + offeredRiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderId").value(offeredRiderId));

        // 8. Rider updates location
        mockMvc.perform(post("/api/riders/" + offeredRiderId + "/location")
                        .header("Authorization", "Bearer " + offeredRiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"lat": 12.9750, "lng": 77.5960}
                                """))
                .andExpect(status().isOk());

        // 9. AI Support grounded answer
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"order_id": "%s", "question": "Where is my order?"}
                                """.formatted(orderId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.riderId").value(offeredRiderId));
    }

    @Test
    void concurrentDispatchAcceptPreventsDoubleAssignmentAndCapacityOverflow() throws Exception {
        MvcResult evalRes = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders": 5, "restaurants": 1, "customers": 1, "near": {"lat": 12.9716, "lng": 77.5946}, "rider_capacity": 1}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode actors = objectMapper.readTree(evalRes.getResponse().getContentAsString());
        String customerToken = actors.get("customers").get(0).get("token").asText();
        String restaurantId = actors.get("restaurants").get(0).get("id").asText();
        String restaurantToken = actors.get("restaurants").get(0).get("token").asText();

        // Create 1 order and mark it READY
        MvcResult createRes = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "race-order-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id": "%s", "total": 200.00}
                                """.formatted(restaurantId)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID orderId = UUID.fromString(objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asText());

        String webhookBody = """
                {"id":"evt_race_1","type":"payment.succeeded","data":{"order_id":"%s","amount":200.00}}
                """.formatted(orderId).trim();
        long nowSec = Instant.now().getEpochSecond();
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowSec + ",v1=" + signWebhook(nowSec, webhookBody, properties.paymentWebhookSecret()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "READY"}
                                """))
                .andExpect(status().isOk());

        // Create 5 pending offers for 5 riders for the SAME order and race all 5 threads to accept
        List<DispatchOffer> raceOffers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID rId = UUID.fromString(actors.get("riders").get(i).get("id").asText());
            DispatchOffer offer = new DispatchOffer(
                    UUID.randomUUID(), orderId, rId, Instant.now(), Instant.now().plusSeconds(30));
            raceOffers.add(offerRepository.save(offer));
        }

        ExecutorService pool = Executors.newFixedThreadPool(5);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (DispatchOffer offer : raceOffers) {
            futures.add(pool.submit(() -> {
                latch.await();
                try {
                    dispatchService.acceptOffer(offer.getRiderId(), offer.getId(),
                            new ActorPrincipal(offer.getRiderId(), Role.RIDER));
                    successes.incrementAndGet();
                } catch (Exception ignored) {
                }
                return null;
            }));
        }
        latch.countDown();
        for (Future<?> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(successes.get()).isEqualTo(1);
    }

    @Test
    void riderSilentOver60SecondsGoesOffline() {
        UUID riderId = UUID.randomUUID();
        actorRepository.save(new Actor(riderId, Role.RIDER, "stale-rider", 12.97, 77.59, 2));
        Instant oldTime = Instant.now().minusSeconds(65);
        locationStore.updateLocation(riderId, 12.97, 77.59, oldTime);

        assertThat(locationStore.getLocation(riderId, Instant.now())).isEmpty();
    }

    private String signWebhook(long timestamp, String rawBody, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal((timestamp + "." + rawBody).getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(raw);
    }
}
