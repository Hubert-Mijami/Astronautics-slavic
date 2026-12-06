package com.encdata.astronautics.api.client;

@FunctionalInterface
public interface CelestialBodyRenderer {
    void render(CelestialBodyRenderContext context);

    // return true when this renderer handled the glow pass
    default boolean renderGlow(CelestialBodyRenderContext context) { return false; }
}
