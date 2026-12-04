package com.encdata.astronautics.mixin;

import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import dev.simulated_team.simulated.content.blocks.docking_connector.DockingConnectorBlockEntity;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DockingConnectorBlockEntity.class)
abstract class SimulatedDockingAtmosphereMixin {
    @Inject(method = "setDock", at = @At("TAIL"))
    private void astronautics$invalidateDockTopology(DockingConnectorBlockEntity otherConnector, boolean isLocked,
                                                    Quaterniondc targetOrientation, Vector3dc relativePos,
                                                    Quaterniondc relativeOrientation, CallbackInfo callback) {
        ShipAtmosphereSystem.invalidateDockTopology();
    }

    @Inject(method = "unDock", at = @At("TAIL"))
    private void astronautics$invalidateDockTopologyAfterRelease(CallbackInfo callback) {
        ShipAtmosphereSystem.invalidateDockTopology();
    }
}
