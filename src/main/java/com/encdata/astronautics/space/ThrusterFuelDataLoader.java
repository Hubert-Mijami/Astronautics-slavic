package com.encdata.astronautics.space;

import com.encdata.astronautics.api.thruster.ThrusterFuel;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.encdata.astronautics.Astronautics;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class ThrusterFuelDataLoader extends SimpleJsonResourceReloadListener {
    private static final String FUEL_DIRECTORY = "astronautics/fuels";
    private static final Gson GSON = new Gson();
    private static volatile Map<ResourceLocation, ThrusterFuel> fuels = Map.of();
    private static volatile boolean reloadComplete;
    public static final ThrusterFuelDataLoader INSTANCE = new ThrusterFuelDataLoader();

    private ThrusterFuelDataLoader() {
        super(GSON, FUEL_DIRECTORY);
    }

    public static Optional<ThrusterFuel> find(ResourceLocation fluid) {
        return Optional.ofNullable(fuels.get(fluid));
    }

    public static ThrusterFuel getFuel(ResourceLocation fluid) {
        return fuels.getOrDefault(fluid, ThrusterFuel.DEFAULT);
    }

    public static boolean isFuel(ResourceLocation fluid) {
        return fuels.containsKey(fluid) || (!reloadComplete && isBuiltInFuel(fluid));
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, ThrusterFuel> loaded = new HashMap<>();
        for (var entry : files.entrySet()) {
            try {
                ThrusterFuel definition = ThrusterFuel.CODEC.parse(JsonOps.INSTANCE, entry.getValue()).getOrThrow();
                if (!entry.getKey().equals(definition.fluid())) {
                    throw new IllegalArgumentException("Fuel resource id must match its fluid id " + definition.fluid());
                }
                loaded.put(definition.fluid(), definition);
            } catch (RuntimeException exception) {
                Astronautics.LOGGER.error("Could not load thruster fuel {}", entry.getKey(), exception);
            }
        }
        fuels = Map.copyOf(loaded);
        reloadComplete = true;
        Astronautics.LOGGER.info("Loaded {} Astronautics thruster fuels", loaded.size());
    }

    private static boolean isBuiltInFuel(ResourceLocation fluid) {
        if (fluid == null || !fluid.getNamespace().equals(Astronautics.MOD_ID)) return false;
        return switch (fluid.getPath()) {
            case "bioethanol", "methanol", "gasoline", "kerosene", "hydrogen" -> true;
            default -> false;
        };
    }

    @Override
    public String getName() {
        return "Astronautics thruster fuels";
    }
}
