package com.encdata.astronautics.api.thruster;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

public record ThrusterFuel(
        ResourceLocation fluid,
        double efficiency,
        double thrustMultiplier,
        int fuelConsumption,
        int requiredThrusterTier,
        double maxAcceleration,
        double maxSpeed
) {
    public static final ThrusterFuel DEFAULT = new ThrusterFuel(
            ResourceLocation.fromNamespaceAndPath("astronautics", "bioethanol"),
            0.45,
            0.55,
            10,
            1,
            8.0,
            40.0
    );

    public static final Codec<ThrusterFuel> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("fluid").forGetter(ThrusterFuel::fluid),
            Codec.DOUBLE.fieldOf("efficiency").forGetter(ThrusterFuel::efficiency),
            Codec.DOUBLE.fieldOf("thrust_multiplier").forGetter(ThrusterFuel::thrustMultiplier),
            Codec.INT.fieldOf("fuel_consumption").forGetter(ThrusterFuel::fuelConsumption),
            Codec.INT.fieldOf("required_thruster_tier").forGetter(ThrusterFuel::requiredThrusterTier),
            Codec.DOUBLE.fieldOf("max_acceleration").forGetter(ThrusterFuel::maxAcceleration),
            Codec.DOUBLE.fieldOf("max_speed").forGetter(ThrusterFuel::maxSpeed)
    ).apply(instance, ThrusterFuel::new));

    public ThrusterFuel {
        if (fluid == null || !Double.isFinite(efficiency) || efficiency <= 0.0
                || !Double.isFinite(thrustMultiplier) || thrustMultiplier < 0.0
                || fuelConsumption <= 0 || requiredThrusterTier <= 0
                || !Double.isFinite(maxAcceleration) || maxAcceleration < 0.0
                || !Double.isFinite(maxSpeed) || maxSpeed < 0.0) {
            throw new IllegalArgumentException("invalid thruster fuel data");
        }
    }
}
