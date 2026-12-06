package com.encdata.astronautics.api.celestial;

import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.OrbitData;
import com.encdata.astronautics.space.SpaceVec3;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DataPackRegistryEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NewRegistryEvent;
import net.neoforged.neoforge.registries.RegistryBuilder;
import org.joml.Vector3d;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class AstronauticsCelestialApi {
    private static final Map<ResourceLocation, CachedBodyTypeData> DECODED_DATA = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, CachedEnvironment> ENVIRONMENTS = new ConcurrentHashMap<>();
    private static final Codec<JsonElement> JSON_ELEMENT_CODEC = Codec.PASSTHROUGH.xmap(
            value -> value.convert(JsonOps.INSTANCE).getValue(),
            value -> new Dynamic<>(JsonOps.INSTANCE, value));
    private static final CelestialBodyType<JsonElement> DEFAULT_PLANET_BODY_TYPE = new DefaultBodyType();
    private static final CelestialBodyType<JsonElement> DEFAULT_MOON_BODY_TYPE = new DefaultBodyType();
    public static final ResourceKey<Registry<CelestialBodyType<?>>> BODY_TYPE_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "celestial_body_type"));
    public static final ResourceKey<Registry<CelestialBodyData>> CELESTIAL_BODY_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "celestial_body"));
    public static final Registry<CelestialBodyType<?>> BODY_TYPE_REGISTRY =
            new RegistryBuilder<>(BODY_TYPE_REGISTRY_KEY).sync(true).create();
    private static final DeferredRegister<CelestialBodyType<?>> BUILTIN_BODY_TYPES =
            DeferredRegister.create(BODY_TYPE_REGISTRY, "astronautics");

    private AstronauticsCelestialApi() {}

    static {
        BUILTIN_BODY_TYPES.register("planet", () -> DEFAULT_PLANET_BODY_TYPE);
        BUILTIN_BODY_TYPES.register("moon", () -> DEFAULT_MOON_BODY_TYPE);
    }

    public static DeferredRegister<CelestialBodyType<?>> createBodyTypes(String modId) {
        return DeferredRegister.create(BODY_TYPE_REGISTRY, Objects.requireNonNull(modId, "modId"));
    }

    public static void registerRegistry(NewRegistryEvent event) {
        Objects.requireNonNull(event, "event").register(BODY_TYPE_REGISTRY);
    }

    public static void registerBodyRegistry(DataPackRegistryEvent.NewRegistry event) {
        Objects.requireNonNull(event, "event").dataPackRegistry(
                CELESTIAL_BODY_REGISTRY_KEY, CelestialBodyData.CODEC, CelestialBodyData.CODEC);
    }

    public static Optional<CelestialBodyData> body(RegistryAccess registryAccess, ResourceLocation id) {
        Objects.requireNonNull(registryAccess, "registryAccess");
        Objects.requireNonNull(id, "id");
        return registryAccess.registryOrThrow(CELESTIAL_BODY_REGISTRY_KEY).getOptional(id);
    }

    public static void registerBuiltinBodyTypes(IEventBus modEventBus) {
        BUILTIN_BODY_TYPES.register(Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static void attachBodyTypes(IEventBus modEventBus, DeferredRegister<CelestialBodyType<?>> bodyTypes) {
        Objects.requireNonNull(bodyTypes, "bodyTypes").register(
                Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static Optional<CelestialBodyType<?>> bodyType(ResourceLocation id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(BODY_TYPE_REGISTRY.get(id));
    }

    public static <T> T decodeBodyTypeData(CelestialBodyData body, CelestialBodyType<T> type) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(type, "type");
        CachedBodyTypeData cached = bodyTypeData(body);
        if (cached == null || cached.type() != type) {
            throw new IllegalArgumentException("The celestial body type is not registered for " + body.typeId());
        }
        if (cached.type() instanceof DefaultBodyType) {
            @SuppressWarnings("unchecked")
            T copy = (T) ((JsonElement) cached.data()).deepCopy();
            return copy;
        }
        @SuppressWarnings("unchecked")
        T data = (T) cached.data();
        return data;
    }

    public static void validateBodyTypeData(CelestialBodyData body) {
        Objects.requireNonNull(body, "body");
        validateBodyTypeData(body, "planet");
    }

    public static void validateBodyTypeData(CelestialBodyData body, String defaultKind) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(defaultKind, "defaultKind");
        CelestialBodyType<?> type = BODY_TYPE_REGISTRY.get(body.typeId());
        if (type == null) {
            throw new IllegalArgumentException("Unknown celestial body type " + body.typeId()
                    + " for body " + body.id());
        }
        Object data = decodeUncached(type, body);
        if (environment(type, body, data) == null) {
            throw new IllegalArgumentException("Celestial body type returned no environment for " + body.id());
        }
        double surfaceDensity = atmosphericDensity(type, body, data, 0.0);
        if (!Double.isFinite(surfaceDensity) || surfaceDensity < 0.0) {
            throw new IllegalArgumentException("Celestial body type returned invalid atmospheric density for "
                    + body.id());
        }
        validateOrbitPreview(body, Objects.requireNonNull(orbitPreview(type, body, data),
                "Celestial body type returned no orbit preview result for " + body.id()));
        String labelKey = navigationLabelKey(type, body, data, defaultKind);
        if (labelKey == null || labelKey.isBlank()) {
            throw new IllegalArgumentException("Celestial body type returned an empty navigation label for "
                    + body.id());
        }
    }

    public static void clearDecodedBodyTypeData() {
        DECODED_DATA.clear();
        ENVIRONMENTS.clear();
    }

    public static void addGravityField(CelestialBodyData body, double dx, double dy, double dz,
                                       Vector3d acceleration, double[] gradient) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(acceleration, "acceleration");
        CachedBodyTypeData cached = bodyTypeData(body);
        if (cached != null) applyGravityField(cached.type(), body, cached.data(),
                dx, dy, dz, acceleration, gradient);
    }

    public static boolean providesAdditionalGravityField(CelestialBodyData body) {
        Objects.requireNonNull(body, "body");
        CachedBodyTypeData cached = bodyTypeData(body);
        return cached != null && providesAdditionalGravityField(cached.type(), body, cached.data());
    }

    public static CelestialEnvironment environment(CelestialBodyData body) {
        Objects.requireNonNull(body, "body");
        CachedEnvironment cached = ENVIRONMENTS.get(body.id());
        if (cached != null && cached.body() == body) return cached.environment();
        return ENVIRONMENTS.compute(body.id(), (id, current) -> current != null && current.body() == body
                ? current : new CachedEnvironment(body, decodeEnvironment(body))).environment();
    }

    public static double atmosphericDensity(CelestialBodyData body, double altitude) {
        Objects.requireNonNull(body, "body");
        if (!Double.isFinite(altitude)) throw new IllegalArgumentException("altitude must be finite");
        CachedBodyTypeData cached = bodyTypeData(body);
        double density = cached == null ? defaultAtmosphericDensity(body, altitude)
                : atmosphericDensity(cached.type(), body, cached.data(), altitude);
        if (!Double.isFinite(density) || density < 0.0) {
            throw new IllegalStateException("Celestial body type returned invalid atmospheric density for "
                    + body.id());
        }
        return density;
    }

    public static Optional<SpaceVec3> orbitOffsetAt(CelestialBodyData body, double timeDays) {
        Objects.requireNonNull(body, "body");
        if (!Double.isFinite(timeDays)) throw new IllegalArgumentException("timeDays must be finite");
        CachedBodyTypeData cached = bodyTypeData(body);
        if (cached == null) return Optional.empty();
        Optional<SpaceVec3> offset = Objects.requireNonNull(
                orbitOffsetAt(cached.type(), body, cached.data(), timeDays),
                "Celestial body type returned no orbit offset result for " + body.id());
        offset.ifPresent(value -> {
            if (!Double.isFinite(value.x()) || !Double.isFinite(value.y()) || !Double.isFinite(value.z())) {
                throw new IllegalStateException("Celestial body type returned a non-finite orbit offset for "
                        + body.id());
            }
        });
        return offset;
    }

    public static Optional<OrbitData> orbitPreview(CelestialBodyData body) {
        Objects.requireNonNull(body, "body");
        CachedBodyTypeData cached = bodyTypeData(body);
        if (cached == null) return Optional.empty();
        Optional<OrbitData> preview = Objects.requireNonNull(
                orbitPreview(cached.type(), body, cached.data()),
                "Celestial body type returned no orbit preview result for " + body.id());
        validateOrbitPreview(body, preview);
        return preview;
    }

    private static void validateOrbitPreview(CelestialBodyData body, Optional<OrbitData> preview) {
        preview.ifPresent(orbit -> {
            if (!Double.isFinite(orbit.distance()) || orbit.distance() < 0.0
                    || !Double.isFinite(orbit.period())
                    || !Double.isFinite(orbit.initialAngle())
                    || !Double.isFinite(orbit.inclination())
                    || !Double.isFinite(orbit.ascendingNode())
                    || !Double.isFinite(orbit.argumentOfPeriapsis())) {
                throw new IllegalStateException("Celestial body type returned invalid orbit preview data for "
                        + body.id());
            }
        });
    }

    public static String navigationLabelKey(CelestialBodyData body, String defaultKind) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(defaultKind, "defaultKind");
        CachedBodyTypeData cached = bodyTypeData(body);
        String key = cached == null ? "gui.astronautics.navigation.kind." + defaultKind
                : navigationLabelKey(cached.type(), body, cached.data(), defaultKind);
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Celestial body type returned an empty navigation label for "
                    + body.id());
        }
        return key;
    }

    private static CachedBodyTypeData bodyTypeData(CelestialBodyData body) {
        CachedBodyTypeData cached = DECODED_DATA.get(body.id());
        if (cached != null && cached.body() == body) return cached;
        CelestialBodyType<?> type = BODY_TYPE_REGISTRY.get(body.typeId());
        if (type == null) return null;
        return DECODED_DATA.compute(body.id(), (id, current) ->
                current != null && current.body() == body && current.type() == type
                        ? current : new CachedBodyTypeData(body, type, decodeUncached(type, body)));
    }

    private static CelestialEnvironment decodeEnvironment(CelestialBodyData body) {
        CachedBodyTypeData cached = bodyTypeData(body);
        return Objects.requireNonNull(cached == null ? CelestialEnvironment.from(body.environment())
                : environment(cached.type(), body, cached.data()),
                "Celestial body type returned no environment for " + body.id());
    }

    private static double defaultAtmosphericDensity(CelestialBodyData body, double altitude) {
        double pressure = Math.max(0.0, body.environment().pressure()) / 101.325;
        double scaleHeight = Math.max(250.0, body.visual().atmosphere().height() * 0.18);
        return pressure * Math.exp(-Math.max(0.0, altitude) / scaleHeight);
    }

    private static <T> T decodeUncached(CelestialBodyType<T> type, CelestialBodyData body) {
        return Objects.requireNonNull(type.decodeData(body.typeData()),
                "Celestial body type decoded null data for " + body.id());
    }

    private static <T> void applyGravityField(CelestialBodyType<T> type, CelestialBodyData body, Object data,
                                              double dx, double dy, double dz, Vector3d acceleration,
                                              double[] gradient) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        type.addGravityField(body, typedData, dx, dy, dz, acceleration, gradient);
    }

    private static <T> boolean providesAdditionalGravityField(CelestialBodyType<T> type,
                                                                 CelestialBodyData body, Object data) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return type.providesAdditionalGravityField(body, typedData);
    }

    private static <T> CelestialEnvironment environment(CelestialBodyType<T> type,
                                                         CelestialBodyData body, Object data) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return type.environment(body, typedData);
    }

    private static <T> double atmosphericDensity(CelestialBodyType<T> type, CelestialBodyData body,
                                                  Object data, double altitude) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return type.atmosphericDensity(body, typedData, altitude);
    }

    private static <T> Optional<SpaceVec3> orbitOffsetAt(CelestialBodyType<T> type, CelestialBodyData body,
                                                          Object data, double timeDays) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return type.orbitOffsetAt(body, typedData, timeDays);
    }

    private static <T> Optional<OrbitData> orbitPreview(CelestialBodyType<T> type, CelestialBodyData body,
                                                         Object data) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return type.orbitPreview(body, typedData);
    }

    private static <T> String navigationLabelKey(CelestialBodyType<T> type, CelestialBodyData body,
                                                  Object data, String defaultKind) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return type.navigationLabelKey(body, typedData, defaultKind);
    }

    private record CachedBodyTypeData(CelestialBodyData body, CelestialBodyType<?> type, Object data) {}

    private record CachedEnvironment(CelestialBodyData body, CelestialEnvironment environment) {}

    private static final class DefaultBodyType implements CelestialBodyType<JsonElement> {
        @Override
        public Codec<JsonElement> dataCodec() {
            return JSON_ELEMENT_CODEC;
        }
    }
}
