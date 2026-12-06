package com.encdata.astronautics.api.atmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

public interface OxygenProvider {
    // return the provider block position in its owning level
    BlockPos getBlockPos();

    Level getLevel();

    boolean isRemoved();

    boolean isPowered();

    boolean hasAvailableOxygen();

    // return only the oxygen removed from this provider during the requested transfer
    OxygenTransferResult supplyOxygen(OxygenTransferRequest request);
}
