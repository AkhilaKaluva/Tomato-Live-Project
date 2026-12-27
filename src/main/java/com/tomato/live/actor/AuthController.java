package com.tomato.live.actor;

import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.security.JwtService;
import com.tomato.live.security.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final ActorRepository actorRepository;
    private final JwtService jwtService;
    private final RiderLocationStore locationStore;

    public AuthController(ActorRepository actorRepository,
                          JwtService jwtService,
                          RiderLocationStore locationStore) {
        this.actorRepository = actorRepository;
        this.jwtService = jwtService;
        this.locationStore = locationStore;
    }

    @PostMapping("/actors")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse createActor(@Valid @RequestBody CreateActorRequest request) {
        UUID id = UUID.randomUUID();
        int capacity = request.capacity() != null ? request.capacity() : 2;
        double lat = request.lat() != null ? request.lat() : 12.9716;
        double lng = request.lng() != null ? request.lng() : 77.5946;
        Actor actor = actorRepository.save(new Actor(id, request.role(), request.name(), lat, lng, capacity));
        if (request.role() == Role.RIDER) {
            locationStore.updateLocation(id, lat, lng, Instant.now());
        }
        String token = jwtService.generateToken(actor.getId(), actor.getRole());
        return new AuthResponse(actor.getId(), actor.getRole(), actor.getName(), token);
    }

    public record CreateActorRequest(
            @NotNull Role role,
            @NotBlank String name,
            Double lat,
            Double lng,
            @Min(1) Integer capacity
    ) {}

    public record AuthResponse(UUID id, Role role, String name, String token) {}
}
