package com.encdata.astronautics.space;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3dc;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CelestialGravity {
    private static final double REFERENCE_EARTH_MASS_KG = 5.97219e24;
    private static final double REFERENCE_RADIUS_BLOCKS = 2_000.0;
    private static final double REFERENCE_GRAVITATIONAL_PARAMETER =
            9.81 * REFERENCE_RADIUS_BLOCKS * REFERENCE_RADIUS_BLOCKS;
    private static volatile CachedSources cachedSources;
    private static volatile SourceIndex cachedSourceIndex;

    private CelestialGravity() {}

    public static List<GravitySource> sourcesAtTime(double timeDays) {
        return sourcesSnapshot(timeDays).sources();
    }

    private static CachedSources sourcesSnapshot(double timeDays) {
        var galaxies = SpaceCatalog.galaxies();
        long timeBits = Double.doubleToLongBits(timeDays);
        CachedSources cached = cachedSources;
        if (cached != null && cached.galaxies() == galaxies && cached.timeBits() == timeBits) return cached;

        List<GravitySource> sources = new ArrayList<>();
        for (GalaxyData galaxy : galaxies.values()) {
            Map<ResourceLocation, SpaceVec3> positions = CelestialPositionResolver.resolve(galaxy, timeDays);
            for (GalaxyData.StarData star : galaxy.stars()) {
                addSource(sources, star.id(), positions.get(star.id()), star.radius(),
                        star.mass(), star.gravityScale(), null);
                addBodies(sources, star.bodies(), positions);
            }
        }
        List<GravitySource> result = List.copyOf(sources);
        CachedSources snapshot = new CachedSources(galaxies, timeBits, result);
        cachedSources = snapshot;
        return snapshot;
    }

    private static Map<ResourceLocation, GravitySource> sourcesById(CachedSources sources) {
        SourceIndex cached = cachedSourceIndex;
        if (cached != null && cached.sources() == sources) return cached.sourcesById();

        Map<ResourceLocation, GravitySource> sourcesById = new HashMap<>();
        for (GravitySource source : sources.sources()) sourcesById.put(source.id(), source);
        SourceIndex index = new SourceIndex(sources, Map.copyOf(sourcesById));
        cachedSourceIndex = index;
        return index.sourcesById();
    }

    public static void addField(SpacePosition position, GravitySource source, Vector3d acceleration,
                                double[] gradient) {
        SpaceVec3 delta = position.deltaWithin(source.position(), Double.MAX_VALUE).orElse(null);
        if (delta == null) return;
        addField(delta.x(), delta.y(), delta.z(), source, acceleration, gradient);
    }

    public static void addField(SpacePosition position, GravitySource source, Vector3d acceleration,
                                double[] gradient, Vector3d delta) {
        if (!position.deltaWithin(source.position(), Double.MAX_VALUE, delta)) return;
        addField(delta.x, delta.y, delta.z, source, acceleration, gradient);
    }

    public static void addField(Vector3d position, GravitySource source, Vector3d acceleration,
                                double[] gradient) {
        SpaceVec3 body = source.absolutePosition();
        addField(body.x() - position.x, body.y() - position.y, body.z() - position.z,
                source, acceleration, gradient);
    }

    private static void addField(double dx, double dy, double dz, GravitySource source, Vector3d acceleration,
                                 double[] gradient) {
        double distanceSquared = dx * dx + dy * dy + dz * dz;
        if (!Double.isFinite(distanceSquared)) return;

        double radius = Math.max(source.radius(), 1.0);
        double radiusSquared = radius * radius;
        boolean insideBody = distanceSquared <= radiusSquared;
        double distanceCubed = insideBody
                ? radiusSquared * radius
                : distanceSquared * Math.sqrt(distanceSquared);
        double scale = REFERENCE_GRAVITATIONAL_PARAMETER
                * (source.massKg() / REFERENCE_EARTH_MASS_KG)
                * source.gravityScale() / distanceCubed;
        if (!Double.isFinite(scale)) return;

        acceleration.add(dx * scale, dy * scale, dz * scale);
        if (gradient == null) {
            if (source.body() != null) {
                AstronauticsCelestialApi.addGravityField(source.body(), dx, dy, dz, acceleration, null);
            }
            return;
        }
        if (insideBody) {
            gradient[0] -= scale;
            gradient[4] -= scale;
            gradient[8] -= scale;
            if (source.body() != null) {
                AstronauticsCelestialApi.addGravityField(source.body(), dx, dy, dz, acceleration, gradient);
            }
            return;
        }

        double inverseDistanceSquared = 1.0 / distanceSquared;
        double radialScale = 3.0 * scale * inverseDistanceSquared;
        gradient[0] += radialScale * dx * dx - scale;
        gradient[1] += radialScale * dx * dy;
        gradient[2] += radialScale * dx * dz;
        gradient[3] += radialScale * dy * dx;
        gradient[4] += radialScale * dy * dy - scale;
        gradient[5] += radialScale * dy * dz;
        gradient[6] += radialScale * dz * dx;
        gradient[7] += radialScale * dz * dy;
        gradient[8] += radialScale * dz * dz - scale;
        if (source.body() != null) {
            AstronauticsCelestialApi.addGravityField(source.body(), dx, dy, dz, acceleration, gradient);
        }
    }

    public static OrbitTarget orbitTarget(ResourceLocation bodyId, Vector3dc shipPosition,
                                          double targetAltitude, double timeDays) {
        if (bodyId == null) return null;
        CachedSources sources = sourcesSnapshot(timeDays);
        GravitySource body = sourcesById(sources).get(bodyId);
        if (body == null) return null;

        Vector3d bodyVelocity = CelestialPositionResolver.bodyVelocity(bodyId, timeDays);
        if (bodyVelocity == null) bodyVelocity = new Vector3d();

        SpaceVec3 bodyPosition = body.absolutePosition();
        Vector3d offset = new Vector3d(bodyPosition.x() - shipPosition.x(),
                bodyPosition.y() - shipPosition.y(), bodyPosition.z() - shipPosition.z());
        double distance = offset.length();
        double orbitRadius = Math.max(body.radius() + targetAltitude, body.radius() + 1.0);
        if (!(distance > 1.0e-6) || !Double.isFinite(distance)
                || !(orbitRadius > 0.0) || !Double.isFinite(orbitRadius)) return null;
        Vector3d radial = offset.negate().div(distance);
        // sample the registered gravity field so custom body gravity contributes to circular speed
        Vector3d targetGravity = new Vector3d();
        Vector3d targetToBody = new Vector3d(radial).mul(-orbitRadius);
        addField(targetToBody.x, targetToBody.y, targetToBody.z, body, targetGravity, null);
        double inwardAcceleration = -targetGravity.dot(radial);
        double circularSpeedSquared = inwardAcceleration * orbitRadius;
        double circularSpeed = circularSpeedSquared > 0.0 && Double.isFinite(circularSpeedSquared)
                ? Math.sqrt(circularSpeedSquared) : 0.0;

        return new OrbitTarget(new Vector3d(bodyPosition.x(), bodyPosition.y(), bodyPosition.z()),
                bodyVelocity, radial, distance, orbitRadius, circularSpeed);
    }

    public static Vector3d orbitHoldVelocity(OrbitTarget orbit, Vector3dc shipVelocity,
                                             double outwardAcceleration, double inwardAcceleration,
                                             double timeStep) {
        Vector3d relativeVelocity = new Vector3d(shipVelocity).sub(orbit.bodyVelocity());
        double radialSpeed = relativeVelocity.dot(orbit.radial());
        double altitudeError = orbit.radius() - orbit.distance();
        double errorMagnitude = Math.abs(altitudeError);
        double brakingAcceleration = altitudeError >= 0.0 ? inwardAcceleration : outwardAcceleration;
        double brakingSpeed = Math.sqrt(2.0 * Math.max(0.0, brakingAcceleration) * errorMagnitude);
        double desiredRadialSpeed = Math.copySign(Math.min(20.0,
                Math.min(errorMagnitude * 0.25, brakingSpeed)), altitudeError);
        double requestedAcceleration = (desiredRadialSpeed - radialSpeed) / timeStep;
        double radialAcceleration = Math.clamp(requestedAcceleration,
                -Math.max(0.0, inwardAcceleration), Math.max(0.0, outwardAcceleration));
        Vector3d tangent = relativeVelocity.fma(-radialSpeed, orbit.radial());
        if (tangent.lengthSquared() < 1.0e-12) {
            Vector3d referenceAxis = Math.abs(orbit.radial().y) < 0.9
                    ? new Vector3d(0.0, 1.0, 0.0) : new Vector3d(1.0, 0.0, 0.0);
            tangent = referenceAxis.cross(orbit.radial(), new Vector3d());
        }
        tangent.normalize().mul(orbit.circularSpeed());
        return new Vector3d(orbit.bodyVelocity()).add(tangent)
                .fma(radialSpeed + radialAcceleration * timeStep, orbit.radial());
    }

    private static void addBodies(List<GravitySource> sources,
                                  Iterable<CelestialBodyData> bodies,
                                  Map<ResourceLocation, SpaceVec3> positions) {
        for (CelestialBodyData body : bodies) {
            addSource(sources, body.id(), positions.get(body.id()), body.radius(),
                    body.mass(), body.gravityScale(), body);
            addBodies(sources, body.bodies(), positions);
        }
    }

    private static void addSource(List<GravitySource> sources, ResourceLocation id, SpaceVec3 bodyPosition,
                                  double radius, double mass, double gravityScale, CelestialBodyData body) {
        boolean customGravity = body != null && AstronauticsCelestialApi.providesAdditionalGravityField(body);
        if (bodyPosition == null || !Double.isFinite(radius) || radius <= 0.0
                || !Double.isFinite(gravityScale)
                || (gravityScale <= 0.0 && !customGravity)) return;
        if ((!Double.isFinite(mass) || mass <= 0.0) && !customGravity) return;

        SpacePosition position = SpacePosition.normalize(
                SpaceGridAddress.ORIGIN, bodyPosition.x(), bodyPosition.y(), bodyPosition.z());
        sources.add(new GravitySource(id, position, bodyPosition, radius,
                Double.isFinite(mass) && mass > 0.0 ? mass : 0.0, gravityScale, body));
    }

    public record GravitySource(ResourceLocation id, SpacePosition position, SpaceVec3 absolutePosition,
                                double radius, double massKg, double gravityScale, CelestialBodyData body) {
        public GravitySource(ResourceLocation id, SpacePosition position, SpaceVec3 absolutePosition,
                             double radius, double massKg, double gravityScale) {
            this(id, position, absolutePosition, radius, massKg, gravityScale, null);
        }
    }

    private record CachedSources(Map<ResourceLocation, GalaxyData> galaxies, long timeBits,
                                 List<GravitySource> sources) {}

    private record SourceIndex(CachedSources sources, Map<ResourceLocation, GravitySource> sourcesById) {}

    public record OrbitTarget(Vector3d bodyPosition, Vector3d bodyVelocity,
                              Vector3d radial, double distance, double radius,
                              double circularSpeed) {
        public OrbitTarget(Vector3d bodyPosition, Vector3d bodyVelocity, Vector3d radial,
                           double distance, double radius) {
            this(bodyPosition, bodyVelocity, radial, distance, radius, 0.0);
        }
    }
}
