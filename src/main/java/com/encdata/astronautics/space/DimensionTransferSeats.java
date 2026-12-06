package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.mixinterface.player_freezing.PlayerFreezeExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class DimensionTransferSeats {
    private static final String RECONNECT_SEAT_KEY = "astronautics_reconnect_seat";
    private static final String SHIP_ID_KEY = "ship_id";
    private static final String SEAT_X_KEY = "seat_x";
    private static final String SEAT_Y_KEY = "seat_y";
    private static final String SEAT_Z_KEY = "seat_z";
    private static final ResourceLocation CREATE_SEAT_ENTITY =
            ResourceLocation.fromNamespaceAndPath("create", "seat");
    private static final Class<?> CREATE_SEAT_BLOCK = loadCreateSeatBlock();

    private DimensionTransferSeats() {}

    static void saveReconnectSeat(ServerPlayer player) {
        if (!SpaceConstants.isSpace(player.level()) || !isCreateSeat(player.getVehicle())
                || !(SpaceShipIntegration.containing(player) instanceof ServerSubLevel subLevel)) {
            player.getPersistentData().remove(RECONNECT_SEAT_KEY);
            return;
        }

        BlockPos seatOffset = createSeatPlotOffset(
                player.serverLevel(), player, player.getVehicle(), subLevel);
        if (seatOffset == null) {
            player.getPersistentData().remove(RECONNECT_SEAT_KEY);
            return;
        }

        CompoundTag savedSeat = new CompoundTag();
        savedSeat.putUUID(SHIP_ID_KEY, subLevel.getUniqueId());
        savedSeat.putInt(SEAT_X_KEY, seatOffset.getX());
        savedSeat.putInt(SEAT_Y_KEY, seatOffset.getY());
        savedSeat.putInt(SEAT_Z_KEY, seatOffset.getZ());
        player.getPersistentData().put(RECONNECT_SEAT_KEY, savedSeat);
    }

    static UUID reconnectShipId(ServerPlayer player) {
        CompoundTag savedSeat = player.getPersistentData().getCompound(RECONNECT_SEAT_KEY);
        return savedSeat.hasUUID(SHIP_ID_KEY) ? savedSeat.getUUID(SHIP_ID_KEY) : null;
    }

    static void clearReconnectSeat(ServerPlayer player) {
        player.getPersistentData().remove(RECONNECT_SEAT_KEY);
    }

    static void restoreReconnectSeat(ServerPlayer player) {
        CompoundTag savedSeat = player.getPersistentData().getCompound(RECONNECT_SEAT_KEY);
        if (savedSeat.isEmpty()) return;
        if (!SpaceConstants.isSpace(player.level()) || player.isPassenger()) {
            player.getPersistentData().remove(RECONNECT_SEAT_KEY);
            return;
        }
        if (((PlayerFreezeExtension) player).sable$getFrozenToSubLevel() != null) return;

        var container = SubLevelContainer.getContainer(player.level());
        if (container == null
                || !(container.getSubLevel(savedSeat.getUUID(SHIP_ID_KEY)) instanceof ServerSubLevel subLevel)
                || subLevel.isRemoved() || subLevel.getLevel() != player.level()) {
            return;
        }
        if (Sable.HELPER.getContaining(player) != subLevel) return;

        BlockPos plotOffset = new BlockPos(savedSeat.getInt(SEAT_X_KEY),
                savedSeat.getInt(SEAT_Y_KEY), savedSeat.getInt(SEAT_Z_KEY));
        BlockPos seatPosition = DimensionTransferGeometry.destinationSeatPosition(subLevel, plotOffset);
        if (Sable.HELPER.getContaining(player.serverLevel(), seatPosition) != subLevel
                || !isCreateSeatBlock(player.serverLevel(), seatPosition)) {
            player.getPersistentData().remove(RECONNECT_SEAT_KEY);
            return;
        }

        for (Entity seatEntity : player.serverLevel().getEntities((Entity) null, new AABB(seatPosition),
                entity -> isCreateSeat(entity) && entity.blockPosition().equals(seatPosition))) {
            if (seatEntity.isVehicle() || !player.startRiding(seatEntity, true)) {
                player.getPersistentData().remove(RECONNECT_SEAT_KEY);
                return;
            }
            player.getPersistentData().remove(RECONNECT_SEAT_KEY);
            return;
        }

        sitOnExactCreateSeatBlock(player.serverLevel(), subLevel, seatPosition, player);
        player.getPersistentData().remove(RECONNECT_SEAT_KEY);
    }

    private static void sitOnExactCreateSeatBlock(ServerLevel level, ServerSubLevel subLevel,
                                                   BlockPos seatPosition, ServerPlayer player) {
        if (Sable.HELPER.getContaining(level, seatPosition) != subLevel
                || !isCreateSeatBlock(level, seatPosition)) return;
        try {
            Class<?> seatBlock = Class.forName(
                    "com.simibubi.create.content.contraptions.actors.seat.SeatBlock");
            seatBlock.getMethod("sitDown", Level.class, BlockPos.class, Entity.class)
                    .invoke(null, level, seatPosition, player);
        } catch (ReflectiveOperationException exception) {
            Astronautics.LOGGER.warn("could not restore {} to Create seat at {}",
                    player.getGameProfile().getName(), seatPosition, exception);
        }
    }

    static boolean isCreateSeat(Entity vehicle) {
        return vehicle != null && BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType())
                .equals(CREATE_SEAT_ENTITY);
    }

    static boolean isValidCreateSeatRide(ServerLevel level, ServerSubLevel subLevel, ServerPlayer player) {
        Entity vehicle = player.getVehicle();
        if (!isCreateSeat(vehicle)) return false;

        BlockPos seatPosition = vehicle.blockPosition();
        return Sable.HELPER.getContaining(level, seatPosition) == subLevel
                && isCreateSeatBlock(level, seatPosition);
    }

    static void sitOnCreateSeatBlock(ServerLevel level, ServerSubLevel subLevel,
                                     BlockPos seatPosition, ServerPlayer player,
                                     Set<BlockPos> reservedSeats) {
        Entity vehicle = player.getVehicle();
        BlockPos vehiclePosition = isCreateSeat(vehicle) ? vehicle.blockPosition() : null;
        BlockPos seat = isCreateSeat(vehicle)
                ? findCreateSeatBlock(level, subLevel, vehiclePosition, 1, reservedSeats)
                : null;
        if (seat == null && seatPosition != null) {
            seat = findCreateSeatBlock(level, subLevel, seatPosition, 1, reservedSeats);
        }
        if (seat == null) {
            Astronautics.LOGGER.warn(
                    "Destination Create seat block missing at {} for {}",
                    seatPosition == null ? vehiclePosition : seatPosition,
                    player.getGameProfile().getName());
            return;
        }
        try {
            Class<?> seatBlock = Class.forName(
                    "com.simibubi.create.content.contraptions.actors.seat.SeatBlock");
            seatBlock.getMethod("sitDown", Level.class,
                    BlockPos.class, Entity.class).invoke(null, level, seat, player);
            reservedSeats.add(seat);
        } catch (ReflectiveOperationException exception) {
            Astronautics.LOGGER.warn(
                    "Could not attach passenger to destination Create seat block {}", seat, exception);
            return;
        }
    }

    static BlockPos createSeatPlotOffset(ServerLevel source, ServerPlayer player, Entity vehicle,
                                         ServerSubLevel subLevel) {
        if (!isCreateSeat(vehicle)) return null;
        for (BlockPos center : List.of(vehicle.blockPosition(), player.getOnPos(),
                vehicle.getOnPos(), vehicle.getOnPosLegacy())) {
            BlockPos seat = findCreateSeatBlock(source, subLevel, center, 1, Set.of());
            if (seat != null) return DimensionTransferGeometry.toPlotOffset(subLevel, seat);
        }
        Astronautics.LOGGER.warn(
                "Could not find source Create seat block for {} in sublevel {}",
                player.getGameProfile().getName(), subLevel.getUniqueId());
        return null;
    }

    static BlockPos findCreateSeatBlock(ServerLevel level, ServerSubLevel subLevel,
                                        BlockPos center, int radius, Set<BlockPos> reservedSeats) {
        if (Sable.HELPER.getContaining(level, center) == subLevel
                && !reservedSeats.contains(center) && isCreateSeatBlock(level, center)) {
            return center;
        }
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    BlockPos candidate = center.offset(dx, dy, dz);
                    if (!reservedSeats.contains(candidate)
                            && Sable.HELPER.getContaining(level, candidate) == subLevel
                            && isCreateSeatBlock(level, candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    static boolean hasDestinationSeats(ServerLevel destination,
                                       Map<UUID, ServerSubLevel> transferred,
                                       Collection<DimensionTransferPassengers.Snapshot> passengers) {
        for (DimensionTransferPassengers.Snapshot passenger : passengers) {
            if (!isCreateSeat(passenger.vehicle()) || passenger.createSeatPlotOffset() == null) continue;
            ServerSubLevel subLevel = transferred.get(passenger.subLevelId());
            if (subLevel == null) return false;
            BlockPos seat = DimensionTransferGeometry.destinationSeatPosition(
                    subLevel, passenger.createSeatPlotOffset());
            if (Sable.HELPER.getContaining(destination, seat) != subLevel
                    || !isCreateSeatBlock(destination, seat)) {
                Astronautics.LOGGER.error(
                        "Refusing transfer: destination seat block {} for {} was not restored in sublevel {}",
                        seat, passenger.player().getGameProfile().getName(), subLevel.getUniqueId());
                return false;
            }
        }
        return true;
    }

    static boolean isCreateSeatBlock(ServerLevel level, BlockPos position) {
        var block = level.getBlockState(position).getBlock();
        if (CREATE_SEAT_BLOCK != null) return CREATE_SEAT_BLOCK.isInstance(block);
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
        return blockId.getNamespace().equals("create") && blockId.getPath().endsWith("_seat");
    }

    private static Class<?> loadCreateSeatBlock() {
        try {
            return Class.forName("com.simibubi.create.content.contraptions.actors.seat.SeatBlock");
        } catch (ClassNotFoundException exception) {
            return null;
        }
    }
}
