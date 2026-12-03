package com.encdata.astronautics.content.blocks.navigation_table;

import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class NavigationTableBlockEntity extends BlockEntity implements BlockEntitySubLevelActor {
    public NavigationTableBlockEntity(BlockPos pos, BlockState state) {
        super(AstronauticsBlockEntities.NAVIGATION_TABLE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NavigationTableBlockEntity table) {
        if (level.getGameTime() % 10L != 0L) return;
        if (Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel ship) {
            NavigationTableAccess.mark(ship.getUniqueId(), pos);
        }
    }

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep) {
        NavigationTableAccess.mark(subLevel.getUniqueId(), worldPosition);
    }
}
