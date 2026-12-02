package com.encdata.astronautics.content.blocks.navigation_module;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class NavigationModuleBlock extends Block implements EntityBlock {
    public static final MapCodec<NavigationModuleBlock> CODEC = simpleCodec(NavigationModuleBlock::new);

    public NavigationModuleBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new NavigationModuleBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide || type != AstronauticsBlockEntities.NAVIGATION_MODULE.get()) return null;
        return (lvl, pos, st, be) -> NavigationModuleBlockEntity.serverTick(
                lvl, pos, st, (NavigationModuleBlockEntity) be);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
