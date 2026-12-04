package com.encdata.astronautics.mixin;

import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class AtmosphereBlockUpdateMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void astronautics$invalidateAtmosphere(BlockPos pos, BlockState state, boolean moving,
                                                   CallbackInfoReturnable<BlockState> callback) {
        BlockState previous = callback.getReturnValue();
        if (previous != null && previous != state) {
            ShipAtmosphereSystem.invalidate(((LevelChunk) (Object) this).getLevel(), pos);
        }
    }
}
