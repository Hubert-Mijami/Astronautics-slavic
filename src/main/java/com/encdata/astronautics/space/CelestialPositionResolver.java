package com.encdata.astronautics.space;

import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.Map;

public final class CelestialPositionResolver {
    private static volatile PositionSnapshot cachedPositions;
    private static volatile BodyPathSnapshot cachedBodyPaths;

    private CelestialPositionResolver() {}

    public static Map<ResourceLocation, SpaceVec3> resolveAll(double timeDays) {
        var galaxies = SpaceCatalog.galaxies();
        long timeBits = Double.doubleToLongBits(timeDays);
        PositionSnapshot cached = cachedPositions;
        if (cached != null && cached.galaxies() == galaxies && cached.timeBits() == timeBits) {
            return cached.positions();
        }

        Map<ResourceLocation, SpaceVec3> positions = resolveAll(galaxies.values(), timeDays);
        cachedPositions = new PositionSnapshot(galaxies, timeBits, positions);
        return positions;
    }

    public static SpaceVec3 resolveBody(
            ResourceLocation bodyId,
            Iterable<GalaxyData> galaxies,
            double timeDays
    ) {
        for (GalaxyData galaxy : galaxies) {
            SpaceVec3 position = resolveBody(bodyId, galaxy, timeDays);
            if (position != null) return position;
        }
        return null;
    }

    public static SpacePosition resolvePosition(
            ResourceLocation bodyId,
            Iterable<GalaxyData> galaxies,
            double timeDays
    ) {
        for (GalaxyData galaxy : galaxies) {
            SpacePosition position = resolvePosition(bodyId, galaxy, timeDays);
            if (position != null) return position;
        }
        return null;
    }

    static Vector3d bodyVelocity(ResourceLocation bodyId, double timeDays) {
        BodyOrbitPath path = bodyPaths().paths().get(bodyId);
        if (path == null) return null;

        double oneSecondInDays = 1.0 / 1200.0;
        SpaceVec3 displacement = path.displacementBetween(
                timeDays - oneSecondInDays * 0.5, timeDays + oneSecondInDays * 0.5);
        return new Vector3d(displacement.x(), displacement.y(), displacement.z());
    }

    private static BodyPathSnapshot bodyPaths() {
        var galaxies = SpaceCatalog.galaxies();
        BodyPathSnapshot cached = cachedBodyPaths;
        if (cached != null && cached.galaxies() == galaxies) return cached;

        Map<ResourceLocation, BodyOrbitPath> paths = new HashMap<>();
        for (GalaxyData galaxy : galaxies.values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                addBodyPaths(star.bodies(), galaxy.timeScale(), null, paths);
            }
        }
        BodyPathSnapshot result = new BodyPathSnapshot(galaxies, Map.copyOf(paths));
        cachedBodyPaths = result;
        return result;
    }

    private static void addBodyPaths(Iterable<CelestialBodyData> bodies, double timeScale,
                                     BodyOrbitPath parent,
                                     Map<ResourceLocation, BodyOrbitPath> paths) {
        for (CelestialBodyData body : bodies) {
            BodyOrbitPath path = new BodyOrbitPath(body, timeScale, parent);
            paths.put(body.id(), path);
            addBodyPaths(body.bodies(), timeScale, path, paths);
        }
    }

    private static SpacePosition resolvePosition(ResourceLocation bodyId, GalaxyData galaxy, double timeDays) {
        SpacePosition galaxyPosition = SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                galaxy.position().x(), galaxy.position().y(), galaxy.position().z());
        double scaledTimeDays = timeDays * galaxy.timeScale();
        for (GalaxyData.StarData star : galaxy.stars()) {
            SpacePosition starPosition = galaxyPosition.add(star.position());
            if (star.id().equals(bodyId)) return starPosition;

            SpacePosition position = findBodyPosition(bodyId, star.bodies(), starPosition, scaledTimeDays);
            if (position != null) return position;
        }
        return null;
    }

    private static SpacePosition findBodyPosition(ResourceLocation bodyId,
                                                  Iterable<CelestialBodyData> bodies,
                                                  SpacePosition parentPosition, double timeDays) {
        for (CelestialBodyData body : bodies) {
            SpacePosition position = parentPosition.add(body.positionAt(timeDays));
            if (body.id().equals(bodyId)) return position;

            SpacePosition nestedPosition = findBodyPosition(bodyId, body.bodies(), position, timeDays);
            if (nestedPosition != null) return nestedPosition;
        }
        return null;
    }

    static SpaceVec3 resolveBody(ResourceLocation bodyId, GalaxyData galaxy, double timeDays) {
        double scaledTimeDays = timeDays * galaxy.timeScale();
        for (GalaxyData.StarData star : galaxy.stars()) {
            SpaceVec3 starPosition = galaxy.position().add(star.position());
            if (star.id().equals(bodyId)) return starPosition;

            SpaceVec3 position = findBody(star.bodies(), starPosition, scaledTimeDays, bodyId);
            if (position != null) return position;
        }
        return null;
    }

    private static SpaceVec3 findBody(
            Iterable<CelestialBodyData> bodies,
            SpaceVec3 parentPosition,
            double timeDays,
            ResourceLocation bodyId
    ) {
        for (CelestialBodyData body : bodies) {
            SpaceVec3 position = parentPosition.add(body.positionAt(timeDays));
            if (body.id().equals(bodyId)) return position;

            SpaceVec3 nestedPosition = findBody(body.bodies(), position, timeDays, bodyId);
            if (nestedPosition != null) return nestedPosition;
        }
        return null;
    }

    public static Map<ResourceLocation, SpaceVec3> resolve(GalaxyData galaxy, double timeDays) {
        Map<ResourceLocation, SpaceVec3> positions = new HashMap<>();
        double scaledTimeDays = timeDays * galaxy.timeScale();

        for (GalaxyData.StarData star : galaxy.stars()) {
            SpaceVec3 starPosition = galaxy.position().add(star.position());
            positions.put(star.id(), starPosition);
            resolveBodies(star.bodies(), starPosition, scaledTimeDays, positions);
        }

        return positions;
    }

    static Map<ResourceLocation, SpaceVec3> resolveAll(
            Iterable<GalaxyData> galaxies, double timeDays) {
        Map<ResourceLocation, SpaceVec3> positions = new HashMap<>();
        for (GalaxyData galaxy : galaxies) {
            resolve(galaxy, timeDays).forEach(positions::putIfAbsent);
        }
        return Map.copyOf(positions);
    }

    private static void resolveBodies(
            Iterable<CelestialBodyData> bodies,
            SpaceVec3 parentPosition,
            double timeDays,
            Map<ResourceLocation, SpaceVec3> positions
    ) {
        for (CelestialBodyData body : bodies) {
            SpaceVec3 bodyPosition = parentPosition.add(body.positionAt(timeDays));
            positions.put(body.id(), bodyPosition);
            resolveBodies(body.bodies(), bodyPosition, timeDays, positions);
        }
    }

    private record PositionSnapshot(Map<ResourceLocation, GalaxyData> galaxies, long timeBits,
                                    Map<ResourceLocation, SpaceVec3> positions) {}

    private record BodyPathSnapshot(Map<ResourceLocation, GalaxyData> galaxies,
                                    Map<ResourceLocation, BodyOrbitPath> paths) {}

    private record BodyOrbitPath(CelestialBodyData body, double timeScale, BodyOrbitPath parent) {
        private SpaceVec3 displacementBetween(double earlierTimeDays, double laterTimeDays) {
            SpaceVec3 parentDisplacement = parent == null ? SpaceVec3.ZERO
                    : parent.displacementBetween(earlierTimeDays, laterTimeDays);
            SpaceVec3 earlier = body.positionAt(earlierTimeDays * timeScale);
            SpaceVec3 later = body.positionAt(laterTimeDays * timeScale);
            return parentDisplacement.add(later.subtract(earlier));
        }
    }
}
