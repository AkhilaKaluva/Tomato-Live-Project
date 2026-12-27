package com.tomato.live.dispatch;

import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
public class DispatchWorker {
    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchQueue dispatchQueue;
    private final DispatchService dispatchService;
    private final DispatchOfferRepository offerRepository;
    private final OrderRepository orderRepository;
    private final ExecutorService workerPool = Executors.newFixedThreadPool(4);
    private volatile boolean running = true;

    public DispatchWorker(DispatchQueue dispatchQueue,
                          DispatchService dispatchService,
                          DispatchOfferRepository offerRepository,
                          OrderRepository orderRepository) {
        this.dispatchQueue = dispatchQueue;
        this.dispatchService = dispatchService;
        this.offerRepository = offerRepository;
        this.orderRepository = orderRepository;
    }

    @PostConstruct
    public void start() {
        for (int i = 0; i < 4; i++) {
            workerPool.submit(this::processLoop);
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        workerPool.shutdownNow();
    }

    private void processLoop() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                UUID orderId = dispatchQueue.take();
                dispatchService.offerNextRider(orderId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.warn("Dispatch worker error: {}", e.getMessage());
            }
        }
    }

    @Scheduled(fixedDelay = 2000)
    @Transactional
    public void expireTimedOutOffersAndRetryUnassigned() {
        Instant now = Instant.now();
        List<DispatchOffer> expired = offerRepository.findByStatusAndExpiresAtBefore(OfferStatus.PENDING, now);
        for (DispatchOffer offer : expired) {
            offer.setStatus(OfferStatus.EXPIRED);
            offerRepository.save(offer);
            dispatchQueue.enqueue(offer.getOrderId());
        }

        List<Order> unassignedReady = orderRepository.findByStatusAndRiderIdIsNull(OrderStatus.READY);
        for (Order order : unassignedReady) {
            if (!offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(order.getId(), OfferStatus.PENDING, now)) {
                dispatchQueue.enqueue(order.getId());
            }
        }
    }
}
