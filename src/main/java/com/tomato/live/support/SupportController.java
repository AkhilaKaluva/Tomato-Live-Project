package com.tomato.live.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.tomato.live.order.OrderService;
import com.tomato.live.security.ActorPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/support")
public class SupportController {
    private final SupportService supportService;
    private final OrderService orderService;

    public SupportController(SupportService supportService, OrderService orderService) {
        this.supportService = supportService;
        this.orderService = orderService;
    }

    @PostMapping("/ask")
    public SupportService.SupportAnswer ask(
            @AuthenticationPrincipal ActorPrincipal principal,
            @Valid @RequestBody SupportAskRequest request) {
        // Ensure caller has permission to view this order
        orderService.getOrder(request.orderId(), principal);
        return supportService.answerQuestion(request.orderId(), request.question());
    }

    public record SupportAskRequest(
            @NotNull @JsonAlias("order_id") UUID orderId,
            @NotBlank String question
    ) {}
}
