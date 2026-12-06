package com.encdata.astronautics.api.celestial;

import com.encdata.astronautics.space.PlanetEnvironmentData;

import java.util.Objects;

public record CelestialEnvironment(
        // meters per second squared
        double gravity,
        // degrees celsius
        double temperature,
        // kilopascals
        double pressure,
        // velocity retention per tick at twenty physics ticks per second
        double airDrag,
        boolean customSkybox,
        // one of x y or z
        String skyRotationAxis,
        boolean oxygen
) {
    public CelestialEnvironment {
        if (!Double.isFinite(gravity) || gravity < 0.0
                || !Double.isFinite(temperature)
                || !Double.isFinite(pressure) || pressure < 0.0
                || !Double.isFinite(airDrag) || airDrag < 0.0 || airDrag > 1.0
                || skyRotationAxis == null
                || !(skyRotationAxis.equalsIgnoreCase("x")
                || skyRotationAxis.equalsIgnoreCase("y")
                || skyRotationAxis.equalsIgnoreCase("z"))) {
            throw new IllegalArgumentException("invalid celestial environment properties");
        }
    }

    public static CelestialEnvironment from(PlanetEnvironmentData environment) {
        Objects.requireNonNull(environment, "environment");
        return new CelestialEnvironment(environment.gravity(), environment.temperature(),
                environment.pressure(), environment.airDrag(), environment.customSkybox(),
                environment.skyRotationAxis(), environment.oxygen());
    }
}
