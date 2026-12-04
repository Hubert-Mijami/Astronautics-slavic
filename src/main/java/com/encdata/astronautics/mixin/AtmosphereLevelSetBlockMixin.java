package com.encdata.astronautics.mixin;

import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
abstract class AtmosphereLevelSetBlockMixin {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"))
    private void astronautics$invalidateAtmosphere(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                                   CallbackInfoReturnable<Boolean> callback) {
        Level level = (Level) (Object) this;
        if (!level.isClientSide && level.getBlockState(pos) != state) {
            ShipAtmosphereSystem.invalidate(level, pos);
        }
    }
}
