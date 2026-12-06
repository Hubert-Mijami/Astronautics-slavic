package com.encdata.astronautics.api.celestial;

import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.OrbitData;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.serialization.Codec;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import org.joml.Vector3d;

import java.util.Optional;
import java.util.Objects;

@FunctionalInterface
public interface CelestialBodyType<T> {
    // decoded data is cached for each catalog body so codec results must remain immutable
    Codec<T> dataCodec();

    default T decodeData(JsonElement data) {
        return Objects.requireNonNull(dataCodec(), "dataCodec").parse(JsonOps.INSTANCE,
                        Objects.requireNonNull(data, "data"))
                .getOrThrow(message -> new IllegalArgumentException("Could not decode celestial body type data: " + message));
    }

    // return true to keep this body as a gravity source when its configured mass is zero
    default boolean providesAdditionalGravityField(CelestialBodyData body, T data) {
        return false;
    }

    // displacement points from the field sample to the body center
    // acceleration is accumulated in place and gradient is a row major 3 by 3 tensor or null
    default void addGravityField(CelestialBodyData body, T data, double dx, double dy, double dz,
                                 Vector3d acceleration, double[] gradient) {}

    // derived from static body data and cached until the catalog changes
    default CelestialEnvironment environment(CelestialBodyData body, T data) {
        return CelestialEnvironment.from(body.environment());
    }

    // density is relative to earth sea level and altitude uses catalog body blocks
    default double atmosphericDensity(CelestialBodyData body, T data, double altitude) {
        double pressure = Math.max(0.0, environment(body, data).pressure()) / 101.325;
        double scaleHeight = Math.max(250.0, body.visual().atmosphere().height() * 0.18);
        return pressure * Math.exp(-Math.max(0.0, altitude) / scaleHeight);
    }

    // timeDays is scaled by the containing galaxy and the returned parent frame offset is added to position
    // return empty to use the standard kepler orbit
    default Optional<SpaceVec3> orbitOffsetAt(CelestialBodyData body, T data, double timeDays) {
        return Optional.empty();
    }

    // preview metadata controls navigation sampling and scale while orbitOffsetAt remains the position source
    default Optional<OrbitData> orbitPreview(CelestialBodyData body, T data) {
        return body.orbit();
    }

    // return the translation key used for this body's category in navigation
    default String navigationLabelKey(CelestialBodyData body, T data, String defaultKind) {
        return "gui.astronautics.navigation.kind." + defaultKind;
    }
}
