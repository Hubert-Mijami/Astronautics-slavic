package com.encdata.astronautics.api.thruster;

import com.encdata.astronautics.space.ThrusterFuelDataLoader;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.Optional;

public final class AstronauticsThrusterApi {
    private AstronauticsThrusterApi() {}

    public static Optional<ThrusterFuel> fuel(ResourceLocation fluid) {
        return ThrusterFuelDataLoader.find(Objects.requireNonNull(fluid, "fluid"));
    }

    public static boolean isFuel(ResourceLocation fluid) {
        return ThrusterFuelDataLoader.isFuel(Objects.requireNonNull(fluid, "fluid"));
    }
}
