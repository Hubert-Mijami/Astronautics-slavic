package com.encdata.astronautics.content.blocks.navigation_module;

import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class NavigationModuleBlockEntity extends BlockEntity implements BlockEntitySubLevelActor {
    public NavigationModuleBlockEntity(BlockPos pos, BlockState state) {
        super(AstronauticsBlockEntities.NAVIGATION_MODULE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NavigationModuleBlockEntity module) {
        if (level.getGameTime() % 10L != 0L) return;
        if (Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel ship) {
            NavigationAccess.mark(ship.getUniqueId());
        }
    }

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep) {
        NavigationAccess.mark(subLevel.getUniqueId());
        NavigationControl.physicsTick(subLevel, handle, timeStep);
    }
}
