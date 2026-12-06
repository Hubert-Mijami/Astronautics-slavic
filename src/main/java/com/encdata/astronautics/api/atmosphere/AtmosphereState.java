package com.encdata.astronautics.api.atmosphere;

import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.Objects;

public record AtmosphereState(
        double freeVolumeM3,
        double temperatureKelvin,
        boolean sealed,
        boolean leaking,
        Map<ResourceLocation, GasSpeciesState> gases
) {
    public AtmosphereState {
        if (!Double.isFinite(freeVolumeM3) || freeVolumeM3 < 0.0
                || !Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0) {
            throw new IllegalArgumentException("atmosphere volume and temperature must be valid");
        }
        gases = Map.copyOf(gases);
        double totalPressurePa = 0.0;
        for (GasSpeciesState gas : gases.values()) {
            totalPressurePa += gas.partialPressurePa();
            if (!Double.isFinite(totalPressurePa)) {
                throw new IllegalArgumentException("total atmosphere pressure must be finite");
            }
        }
    }

    public GasSpeciesState gas(ResourceLocation species) {
        return gases.getOrDefault(Objects.requireNonNull(species, "species"), GasSpeciesState.ZERO);
    }

    public double totalPressurePa() {
        double total = 0.0;
        for (GasSpeciesState gas : gases.values()) total += gas.partialPressurePa();
        return total;
    }
}
