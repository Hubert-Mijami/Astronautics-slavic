package com.encdata.astronautics.space;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.List;
import java.util.Optional;

public record CelestialBodyData(
        ResourceLocation id,
        String name,
        String type,
        JsonElement typeData,
        SpaceVec3 position,
        double radius,
        double mass,
        double gravityScale,
        Optional<OrbitData> orbit,
        Optional<ResourceLocation> dimension,
        PlanetEnvironmentData environment,
        CelestialVisualData visual,
        List<ResourceLocation> bodyIds
) {
    private static final double FULL_ROTATION_RADIANS = Math.PI * 2.0;
    private static final Codec<JsonElement> JSON_ELEMENT_CODEC = Codec.PASSTHROUGH.xmap(
            value -> value.convert(JsonOps.INSTANCE).getValue(),
            value -> new Dynamic<>(JsonOps.INSTANCE, value));

    public CelestialBodyData {
        typeData = typeData == null ? JsonNull.INSTANCE : typeData.deepCopy();
        bodyIds = List.copyOf(bodyIds);
    }

    private static Codec<CelestialBodyData> createCodec() {
        return RecordCodecBuilder.create(instance -> instance.group(
                ResourceLocation.CODEC.fieldOf("id").forGetter(CelestialBodyData::id),
                Codec.STRING.fieldOf("name").forGetter(CelestialBodyData::name),
                Codec.STRING.fieldOf("type").forGetter(CelestialBodyData::type),
                JSON_ELEMENT_CODEC.optionalFieldOf("type_data", JsonNull.INSTANCE).forGetter(CelestialBodyData::typeData),
                SpaceVec3.CODEC.optionalFieldOf("position", SpaceVec3.ZERO).forGetter(CelestialBodyData::position),
                Codec.DOUBLE.optionalFieldOf("radius", 1.0).forGetter(CelestialBodyData::radius),
                Codec.DOUBLE.optionalFieldOf("mass", 0.0).forGetter(CelestialBodyData::mass),
                Codec.DOUBLE.optionalFieldOf("gravity_scale", 1.0).forGetter(CelestialBodyData::gravityScale),
                OrbitData.CODEC.optionalFieldOf("orbit").forGetter(CelestialBodyData::orbit),
                ResourceLocation.CODEC.optionalFieldOf("dimension").forGetter(CelestialBodyData::dimension),
                PlanetEnvironmentData.CODEC.optionalFieldOf("environment", PlanetEnvironmentData.EARTH_LIKE)
                        .forGetter(CelestialBodyData::environment),
                CelestialVisualData.CODEC.optionalFieldOf("visual", CelestialVisualData.defaults())
                        .forGetter(CelestialBodyData::visual),
                ResourceLocation.CODEC.listOf().optionalFieldOf("bodies", List.of())
                        .forGetter(CelestialBodyData::bodyIds)
        ).apply(instance, CelestialBodyData::new));
    }

    public static final Codec<CelestialBodyData> CODEC = Codec.lazyInitialized(CelestialBodyData::createCodec);

    public CelestialBodyData(ResourceLocation id, String name, String type, SpaceVec3 position,
                             double radius, double mass, double gravityScale, Optional<OrbitData> orbit,
                             Optional<ResourceLocation> dimension, PlanetEnvironmentData environment,
                             CelestialVisualData visual, List<ResourceLocation> bodies) {
        this(id, name, type, JsonNull.INSTANCE, position, radius, mass, gravityScale, orbit,
                dimension, environment, visual, bodies);
    }

    public List<CelestialBodyData> bodies() {
        return SpaceCatalog.bodies(bodyIds);
    }

    public ResourceLocation typeId() {
        ResourceLocation parsed = ResourceLocation.tryParse(type.contains(":") ? type : "astronautics:" + type);
        if (parsed == null) throw new IllegalStateException("Invalid celestial body type " + type);
        return parsed;
    }

    @Override
    public JsonElement typeData() {
        return typeData.deepCopy();
    }

    public SpaceVec3 positionAt(double timeDays) {
        var customOrbitOffset = AstronauticsCelestialApi.orbitOffsetAt(this, timeDays);
        if (customOrbitOffset.isPresent()) return position.add(customOrbitOffset.get());
        if (orbit.isEmpty()) return position;
        OrbitData orbitData = orbit.get();
        if (orbitData.period() <= 0.0) return position;

        double eccentricity = orbitData.eccentricity();
        double orbitalPhase = (timeDays % orbitData.period()) / orbitData.period()
                * FULL_ROTATION_RADIANS;
        double meanAnomaly = Math.IEEEremainder(
                Math.toRadians(Math.IEEEremainder(orbitData.initialAngle(), 360.0)) + orbitalPhase,
                FULL_ROTATION_RADIANS);
        double eccentricAnomaly = solveEccentricAnomaly(meanAnomaly, eccentricity);

        double semiMajorAxis = orbitData.distance();
        double orbitalX = semiMajorAxis * (Math.cos(eccentricAnomaly) - eccentricity);
        double orbitalZ = semiMajorAxis * Math.sqrt(1.0 - eccentricity * eccentricity)
                * Math.sin(eccentricAnomaly);

        Quaterniond orbitalRotation = new Quaterniond()
                .rotateY(Math.toRadians(orbitData.ascendingNode()))
                .rotateX(Math.toRadians(orbitData.inclination()))
                .rotateY(Math.toRadians(orbitData.argumentOfPeriapsis()));
        Vector3d orbitalPosition = orbitalRotation.transform(new Vector3d(orbitalX, 0.0, orbitalZ));

        return position.add(new SpaceVec3(orbitalPosition.x, orbitalPosition.y, orbitalPosition.z));
    }

    private static double solveEccentricAnomaly(double meanAnomaly, double eccentricity) {
        double lower = meanAnomaly - eccentricity;
        double upper = meanAnomaly + eccentricity;
        double eccentricAnomaly = meanAnomaly
                + Math.copySign(0.85 * eccentricity, Math.sin(meanAnomaly));
        eccentricAnomaly = Math.clamp(eccentricAnomaly, lower, upper);

        for (int iteration = 0; iteration < 64; iteration++) {
            double residual = eccentricAnomaly - eccentricity * Math.sin(eccentricAnomaly) - meanAnomaly;
            if (residual == 0.0) return eccentricAnomaly;
            if (residual > 0.0) upper = eccentricAnomaly;
            else lower = eccentricAnomaly;

            double midpoint = lower + (upper - lower) * 0.5;
            if (midpoint == lower || midpoint == upper) return midpoint;

            double derivative = 1.0 - eccentricity * Math.cos(eccentricAnomaly);
            double newtonStep = eccentricAnomaly - residual / derivative;
            eccentricAnomaly = Double.isFinite(newtonStep) && newtonStep > lower && newtonStep < upper
                    ? newtonStep : midpoint;
        }
        return lower + (upper - lower) * 0.5;
    }
}
