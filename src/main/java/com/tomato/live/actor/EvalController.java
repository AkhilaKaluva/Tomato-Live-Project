package com.tomato.live.actor;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.live.common.ApiException;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.security.JwtService;
import com.tomato.live.security.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@RestController
@RequestMapping("/api/eval")
public class EvalController {
    private final AppProperties properties;
    private final ActorRepository actorRepository;
    private final JwtService jwtService;
    private final RiderLocationStore locationStore;

    public EvalController(AppProperties properties,
                          ActorRepository actorRepository,
                          JwtService jwtService,
                          RiderLocationStore locationStore) {
        this.properties = properties;
        this.actorRepository = actorRepository;
        this.jwtService = jwtService;
        this.locationStore = locationStore;
    }

    @PostMapping("/actors")
    public EvalActorsResponse createActors(@Valid @RequestBody EvalActorsRequest request) {
        if (!properties.evalEnabled()) {
            throw ApiException.notFound("Eval hooks are disabled");
        }

        int riderCapacity = request.riderCapacity() != null ? request.riderCapacity() : 2;
        double baseLat = request.near() != null ? request.near().lat() : 12.9716;
        double baseLng = request.near() != null ? request.near().lng() : 77.5946;

        List<RiderDto> riders = new ArrayList<>();
        List<Actor> toSave = new ArrayList<>();
        Instant now = Instant.now();

        for (int i = 0; i < request.riders(); i++) {
            UUID id = UUID.randomUUID();
            double lat = baseLat + ThreadLocalRandom.current().nextDouble(-0.005, 0.005);
            double lng = baseLng + ThreadLocalRandom.current().nextDouble(-0.005, 0.005);
            Actor rider = new Actor(id, Role.RIDER, "eval-rider-" + i, lat, lng, riderCapacity);
            toSave.add(rider);
            locationStore.updateLocation(id, lat, lng, now);
            riders.add(new RiderDto(id, jwtService.generateToken(id, Role.RIDER), riderCapacity));
        }

        List<ActorTokenDto> restaurants = new ArrayList<>();
        for (int i = 0; i < request.restaurants(); i++) {
            UUID id = UUID.randomUUID();
            double lat = baseLat + ThreadLocalRandom.current().nextDouble(-0.008, 0.008);
            double lng = baseLng + ThreadLocalRandom.current().nextDouble(-0.008, 0.008);
            toSave.add(new Actor(id, Role.RESTAURANT, "eval-restaurant-" + i, lat, lng, 0));
            restaurants.add(new ActorTokenDto(id, jwtService.generateToken(id, Role.RESTAURANT)));
        }

        List<ActorTokenDto> customers = new ArrayList<>();
        for (int i = 0; i < request.customers(); i++) {
            UUID id = UUID.randomUUID();
            double lat = baseLat + ThreadLocalRandom.current().nextDouble(-0.01, 0.01);
            double lng = baseLng + ThreadLocalRandom.current().nextDouble(-0.01, 0.01);
            toSave.add(new Actor(id, Role.CUSTOMER, "eval-customer-" + i, lat, lng, 0));
            customers.add(new ActorTokenDto(id, jwtService.generateToken(id, Role.CUSTOMER)));
        }

        actorRepository.saveAll(toSave);
        return new EvalActorsResponse(riders, restaurants, customers);
    }

    public record NearPoint(@NotNull Double lat, @NotNull Double lng) {}

    public record EvalActorsRequest(
            @Min(0) @Max(1000) int riders,
            @Min(0) @Max(1000) int restaurants,
            @Min(0) @Max(1000) int customers,
            NearPoint near,
            @JsonProperty("rider_capacity") @Min(1) @Max(10) Integer riderCapacity
    ) {}

    public record RiderDto(UUID id, String token, int capacity) {}

    public record ActorTokenDto(UUID id, String token) {}

    public record EvalActorsResponse(
            List<RiderDto> riders,
            List<ActorTokenDto> restaurants,
            List<ActorTokenDto> customers
    ) {}
}
