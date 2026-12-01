package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.content.items.SpaceSuitItem;
import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingBreatheEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

@EventBusSubscriber(modid = Astronautics.MOD_ID, bus = EventBusSubscriber.Bus.GAME)
public final class SpaceDimensionRules {
    private SpaceDimensionRules() {}

    @SubscribeEvent
    public static void onSpaceLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof Level level && SpaceConstants.isSpace(level)) {
            SpaceWorldBorderRegistry.mark(level.getWorldBorder());
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level) ShipAtmosphereSystem.clearWorld(level);
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof Level level) {
            ShipAtmosphereSystem.onWorldChunkLoaded(level, event.getChunk().getPos());
        }
    }

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (!SpaceConstants.isSpace(event.getEntity().level())) {
            return;
        }
        if (!(event.getEntity() instanceof Player)
                && SpaceShipIntegration.containing(event.getEntity()) == null) {
            event.getEntity().setNoGravity(true);
        }
        event.getEntity().resetFallDistance();
    }

    @SubscribeEvent
    public static void onEntityTickPost(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity livingEntity)) {
            return;
        }
        if (livingEntity instanceof Player player) {
            SpaceFlightPhysics.tickPlayer(player);
        } else {
            SpaceFlightPhysics.tickLivingEntity(livingEntity);
            ShipAtmosphereSystem.tickLivingEntity(livingEntity);
        }
    }

    @SubscribeEvent
    public static void onLivingBreathe(LivingBreatheEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide || event.canBreathe() || !SpaceSuitItem.hasSealedSuit(entity)) return;
        if (SpaceSuitItem.consumeBreathableAir(entity)) event.setCanBreathe(true);
    }

    @SubscribeEvent
    public static void onVoidDamage(LivingIncomingDamageEvent event) {
        if (SpaceConstants.isSpace(event.getEntity().level())
                && event.getSource().is(DamageTypes.FELL_OUT_OF_WORLD)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (onBlockChanged(event.getLevel(), event.getPos())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (onBlockChanged(event.getLevel(), event.getPos())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        if (!(event.getLevel() instanceof Level level)) return;
        BlockPos pos = event.getPos();
        if (hasOpenState(event.getState())) {
            ShipAtmosphereSystem.invalidate(level, pos);
            return;
        }
        for (Direction direction : event.getNotifiedSides()) {
            BlockPos neighbor = pos.relative(direction);
            if (hasOpenState(level.getBlockState(neighbor))) {
                ShipAtmosphereSystem.invalidate(level, neighbor);
            }
        }
    }

    @SubscribeEvent
    public static void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getEntity().level();
        if (hasOpenState(level.getBlockState(event.getPos()))) {
            ShipAtmosphereSystem.invalidate(level, event.getPos());
        }
        if (SpaceConstants.isSpace(level) && !SpaceShipIntegration.isInsideShip(level, event.getPos())) {
            event.setUseBlock(TriState.FALSE);
            event.setUseItem(TriState.FALSE);
            event.setCanceled(true);
        }
    }

    private static boolean onBlockChanged(Object level, BlockPos pos) {
        if (!(level instanceof Level actual)) return false;
        ShipAtmosphereSystem.invalidate(actual, pos);
        return SpaceConstants.isSpace(actual) && !SpaceShipIntegration.isInsideShip(actual, pos);
    }

    private static boolean hasOpenState(BlockState state) {
        return state.hasProperty(BlockStateProperties.OPEN);
    }

}
