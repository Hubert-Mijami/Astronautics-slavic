package com.encdata.astronautics.space;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.api.celestial.CelestialEnvironment;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

public final class SpaceCatalog {
    private static volatile CatalogSnapshot catalog = CatalogSnapshot.EMPTY;
    private static volatile long revision;

    private SpaceCatalog() {}

    public static void replace(Map<ResourceLocation, GalaxyData> galaxies, RegistryAccess registryAccess) {
        CatalogSnapshot next = snapshot(galaxies, bodyDefinitions(registryAccess));
        catalog = next;
        AstronauticsCelestialApi.clearDecodedBodyTypeData();
        revision++;
    }

    public static void replaceFromNetwork(Map<ResourceLocation, GalaxyData> galaxies,
                                          RegistryAccess registryAccess) {
        CatalogSnapshot next = snapshot(galaxies, bodyDefinitions(registryAccess));
        catalog = next;
        AstronauticsCelestialApi.clearDecodedBodyTypeData();
        revision++;
    }

    public static void clear() {
        catalog = CatalogSnapshot.EMPTY;
        AstronauticsCelestialApi.clearDecodedBodyTypeData();
        revision++;
    }

    private static Map<ResourceLocation, CelestialBodyData> bodyDefinitions(RegistryAccess registryAccess) {
        Registry<CelestialBodyData> registry = registryAccess.registryOrThrow(
                AstronauticsCelestialApi.CELESTIAL_BODY_REGISTRY_KEY);
        Map<ResourceLocation, CelestialBodyData> bodies = new HashMap<>();
        registry.forEach(body -> {
            ResourceLocation id = registry.getKey(body);
            if (!id.equals(body.id())) {
                throw new IllegalArgumentException("Celestial body registry key does not match body id " + body.id());
            }
            bodies.put(id, body);
        });
        return Map.copyOf(bodies);
    }

    private static CatalogSnapshot snapshot(Map<ResourceLocation, GalaxyData> galaxies,
                                             Map<ResourceLocation, CelestialBodyData> bodyDefinitions) {
        Map<ResourceLocation, GalaxyData> galaxyCopy = Map.copyOf(galaxies);
        Map<ResourceLocation, CelestialBodyData> bodiesById = new HashMap<>();
        Map<ResourceLocation, CelestialBodyData> bodiesByDimension = new HashMap<>();
        List<ResourceLocation> bodyIds = new ArrayList<>();
        Set<ResourceLocation> celestialIds = new HashSet<>();
        for (var galaxyEntry : new TreeMap<>(galaxyCopy).entrySet()) {
            GalaxyData galaxy = galaxyEntry.getValue();
            if (!galaxyEntry.getKey().equals(galaxy.id())) {
                throw new IllegalArgumentException("Galaxy map key does not match galaxy id " + galaxy.id());
            }
            requireFinitePosition(galaxy.position(), galaxy.id().toString(), "position");
            requireFinite(galaxy.timeScale(), galaxy.id().toString(), "time scale");
            for (GalaxyData.StarData star : galaxy.stars()) {
                validateStar(star);
                if (!celestialIds.add(star.id())) {
                    throw new IllegalArgumentException("Duplicate celestial object id: " + star.id());
                }
                List<CelestialBodyData> starBodies = bodies(star.bodyIds(), bodyDefinitions);
                indexBodies(starBodies, bodyDefinitions, bodiesById, bodiesByDimension, bodyIds, celestialIds, false);
            }
        }
        bodyIds.sort(ResourceLocation::compareTo);
        List<CelestialBodyData> dimensionedBodies = new ArrayList<>(bodiesByDimension.values());
        dimensionedBodies.sort((first, second) -> first.id().compareTo(second.id()));
        return new CatalogSnapshot(galaxyCopy, Map.copyOf(bodiesById),
                Map.copyOf(bodiesByDimension), List.copyOf(bodyIds), List.copyOf(dimensionedBodies));
    }

    private static void validateStar(GalaxyData.StarData star) {
        String id = star.id().toString();
        requireFinitePosition(star.position(), id, "position");
        requirePositive(star.radius(), id, "radius");
        requireNonnegative(star.mass(), id, "mass");
        requireNonnegative(star.gravityScale(), id, "gravity scale");
        requireNonnegative(star.luminosity(), id, "luminosity");
        requireNonnegative(star.temperature(), id, "temperature");
    }

    private static void validateBody(CelestialBodyData body) {
        String id = body.id().toString();
        requireFinitePosition(body.position(), id, "position");
        requirePositive(body.radius(), id, "radius");
        requireNonnegative(body.mass(), id, "mass");
        requireNonnegative(body.gravityScale(), id, "gravity scale");
        body.orbit().ifPresent(orbit -> {
            requireNonnegative(orbit.distance(), id, "orbit distance");
            requireFinite(orbit.period(), id, "orbit period");
            requireFinite(orbit.initialAngle(), id, "orbit initial angle");
            requireFinite(orbit.inclination(), id, "orbit inclination");
            requireFinite(orbit.eccentricity(), id, "orbit eccentricity");
            requireFinite(orbit.ascendingNode(), id, "orbit ascending node");
            requireFinite(orbit.argumentOfPeriapsis(), id, "orbit argument of periapsis");
        });
    }

    private static void requireFinitePosition(SpaceVec3 position, String id, String field) {
        requireFinite(position.x(), id, field + " x");
        requireFinite(position.y(), id, field + " y");
        requireFinite(position.z(), id, field + " z");
    }

    private static void requirePositive(double value, String id, String field) {
        requireFinite(value, id, field);
        if (value <= 0.0) throw invalidCelestialValue(id, field);
    }

    private static void requireNonnegative(double value, String id, String field) {
        requireFinite(value, id, field);
        if (value < 0.0) throw invalidCelestialValue(id, field);
    }

    private static void requireFinite(double value, String id, String field) {
        if (!Double.isFinite(value)) throw invalidCelestialValue(id, field);
    }

    private static IllegalArgumentException invalidCelestialValue(String id, String field) {
        return new IllegalArgumentException("celestial object " + id + " has invalid " + field);
    }

    public static Map<ResourceLocation, GalaxyData> galaxies() {
        return catalog.galaxies();
    }

    public static List<CelestialBodyData> bodies(List<ResourceLocation> ids) {
        List<CelestialBodyData> bodies = new ArrayList<>(ids.size());
        for (ResourceLocation id : ids) {
            CelestialBodyData body = catalog.bodiesById().get(id);
            if (body == null) {
                throw new IllegalStateException("Galaxy references unregistered celestial body " + id);
            }
            bodies.add(body);
        }
        return List.copyOf(bodies);
    }

    private static List<CelestialBodyData> bodies(List<ResourceLocation> ids,
                                                 Map<ResourceLocation, CelestialBodyData> definitions) {
        List<CelestialBodyData> bodies = new ArrayList<>(ids.size());
        for (ResourceLocation id : ids) {
            CelestialBodyData body = definitions.get(id);
            if (body == null) {
                throw new IllegalArgumentException("Galaxy references unregistered celestial body " + id);
            }
            bodies.add(body);
        }
        return List.copyOf(bodies);
    }

    public static long revision() { return revision; }

    public static boolean isPlanetDimension(ResourceKey<Level> dimension) {
        return catalog.bodiesByDimension().containsKey(dimension.location());
    }

    public static Optional<CelestialBodyData> bodyForDimension(ResourceKey<Level> dimension) {
        return Optional.ofNullable(catalog.bodiesByDimension().get(dimension.location()));
    }

    public static Optional<CelestialBodyData> body(ResourceLocation id) {
        return Optional.ofNullable(catalog.bodiesById().get(id));
    }

    public static List<ResourceLocation> bodyIds() {
        return catalog.bodyIds();
    }

    public static List<CelestialBodyData> dimensionedBodies() {
        return catalog.dimensionedBodies();
    }

    public static PlanetEnvironmentData environmentForDimension(ResourceKey<Level> dimension) {
        CelestialBodyData body = catalog.bodiesByDimension().get(dimension.location());
        return body == null ? PlanetEnvironmentData.EARTH_LIKE : body.environment();
    }

    public static boolean hasOxygen(ResourceKey<Level> dimension) {
        return environmentPropertiesForDimension(dimension).oxygen();
    }

    public static CelestialEnvironment environmentPropertiesForDimension(ResourceKey<Level> dimension) {
        CelestialBodyData body = catalog.bodiesByDimension().get(dimension.location());
        return body == null ? CelestialEnvironment.from(PlanetEnvironmentData.EARTH_LIKE)
                : AstronauticsCelestialApi.environment(body);
    }

    public static boolean usesCustomSkybox(ResourceKey<Level> dimension) {
        return environmentPropertiesForDimension(dimension).customSkybox();
    }

    private static void indexBodies(Iterable<CelestialBodyData> bodies,
                                    Map<ResourceLocation, CelestialBodyData> definitions,
                                    Map<ResourceLocation, CelestialBodyData> bodiesById,
                                    Map<ResourceLocation, CelestialBodyData> bodiesByDimension,
                                    List<ResourceLocation> bodyIds,
                                    Set<ResourceLocation> celestialIds,
                                    boolean moon) {
        for (CelestialBodyData body : bodies) {
            if (!celestialIds.add(body.id())) {
                throw new IllegalArgumentException("Duplicate celestial object id: " + body.id());
            }
            validateBody(body);
            AstronauticsCelestialApi.validateBodyTypeData(body, moon ? "moon" : "planet");
            CelestialBodyData previous = bodiesById.putIfAbsent(body.id(), body);
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate celestial body id: " + body.id());
            }
            body.dimension().ifPresent(dimension -> {
                CelestialBodyData dimensionPrevious = bodiesByDimension.putIfAbsent(dimension, body);
                if (dimensionPrevious != null) {
                    throw new IllegalArgumentException("Multiple celestial bodies use dimension " + dimension);
                }
            });
            bodyIds.add(body.id());
            indexBodies(bodies(body.bodyIds(), definitions), definitions, bodiesById, bodiesByDimension,
                    bodyIds, celestialIds, true);
        }
    }

    private record CatalogSnapshot(Map<ResourceLocation, GalaxyData> galaxies,
                                   Map<ResourceLocation, CelestialBodyData> bodiesById,
                                   Map<ResourceLocation, CelestialBodyData> bodiesByDimension,
                                   List<ResourceLocation> bodyIds,
                                   List<CelestialBodyData> dimensionedBodies) {
        private static final CatalogSnapshot EMPTY = new CatalogSnapshot(
                Map.of(), Map.of(), Map.of(), List.of(), List.of());
    }
}
