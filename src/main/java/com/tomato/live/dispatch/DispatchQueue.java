package com.tomato.live.dispatch;

import com.tomato.live.order.OrderService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

@Component
public class DispatchQueue {
    private final BlockingQueue<UUID> queue = new LinkedBlockingQueue<>();
    private final DispatchOfferRepository offerRepository;

    public DispatchQueue(DispatchOfferRepository offerRepository) {
        this.offerRepository = offerRepository;
    }

    public void enqueue(UUID orderId) {
        queue.offer(orderId);
    }

    public UUID take() throws InterruptedException {
        return queue.take();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderReady(OrderService.OrderReadyEvent event) {
        enqueue(event.orderId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderCancelled(OrderService.OrderCancelledEvent event) {
        offerRepository.cancelAllPendingForOrder(event.orderId());
    }
}
