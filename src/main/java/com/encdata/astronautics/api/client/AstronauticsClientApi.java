package com.encdata.astronautics.api.client;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class AstronauticsClientApi {
    private static final Map<ResourceLocation, CelestialBodyRenderer> BODY_RENDERERS = new ConcurrentHashMap<>();

    private AstronauticsClientApi() {}

    public static void registerCelestialBodyRenderer(ResourceLocation type, CelestialBodyRenderer renderer) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(renderer, "renderer");
        if (AstronauticsCelestialApi.bodyType(type).isEmpty()) {
            throw new IllegalArgumentException("Cannot register a renderer for unknown celestial body type " + type);
        }
        if (BODY_RENDERERS.putIfAbsent(type, renderer) != null) {
            throw new IllegalStateException("A celestial body renderer is already registered for " + type);
        }
    }

    public static CelestialBodyRenderer celestialBodyRenderer(ResourceLocation type) {
        return BODY_RENDERERS.get(Objects.requireNonNull(type, "type"));
    }
}
