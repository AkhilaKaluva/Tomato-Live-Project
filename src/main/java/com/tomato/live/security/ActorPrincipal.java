package com.tomato.live.security;

import java.util.UUID;

public record ActorPrincipal(UUID id, Role role) {
}
