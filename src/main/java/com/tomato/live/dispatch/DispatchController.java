package com.tomato.live.dispatch;

import com.tomato.live.order.OrderDto;
import com.tomato.live.security.ActorPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
public class DispatchController {
    private final DispatchService dispatchService;

    public DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping("/{id}/offers")
    public OffersResponse getOffers(
            @PathVariable UUID id,
            @AuthenticationPrincipal ActorPrincipal principal) {
        return new OffersResponse(dispatchService.getActiveOffers(id, principal));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    public OrderDto acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            @AuthenticationPrincipal ActorPrincipal principal) {
        return dispatchService.acceptOffer(id, offerId, principal);
    }

    public record OffersResponse(List<DispatchService.OfferDto> offers) {}
}
