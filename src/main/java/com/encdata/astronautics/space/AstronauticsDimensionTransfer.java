package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import dev.egg.dimensionalsable.SubLevelWarper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AstronauticsDimensionTransfer {
    private static final Set<UUID> PENDING_PLAYER_TRANSFERS = new HashSet<>();
    private static final Set<UUID> TRANSFERRING_SHIPS = new HashSet<>();
    private static boolean shuttingDown;

    private AstronauticsDimensionTransfer() {}

    public static void beginShutdown() {
        shuttingDown = true;
        DimensionTransferTracking.clear();
        PENDING_PLAYER_TRANSFERS.clear();
        Astronautics.LOGGER.info("Stopped Astronautics transfer work before world save");
    }

    public static void resetShutdownState() {
        shuttingDown = false;
    }

    public static boolean isPlayerTransferPending(UUID playerId) {
        return PENDING_PLAYER_TRANSFERS.contains(playerId);
    }

    public static boolean isShipTransferInProgress(UUID shipId) {
        return TRANSFERRING_SHIPS.contains(shipId);
    }

    public static void savePlayerSeat(ServerPlayer player) {
        DimensionTransferSeats.saveReconnectSeat(player);
    }

    public static void restorePlayerSeat(ServerPlayer player) {
        DimensionTransferSeats.restoreReconnectSeat(player);
    }

    public static UUID reconnectSeatShipId(ServerPlayer player) {
        return DimensionTransferSeats.reconnectShipId(player);
    }

    public static void clearReconnectSeat(ServerPlayer player) {
        DimensionTransferSeats.clearReconnectSeat(player);
    }

    public static SpaceVec3 planetReturnPosition() {
        return new SpaceVec3(0.0, AstronauticsServerConfig.INSTANCE.planetArrivalYBlocks(), 0.0);
    }

    public static void preparePlayerForDimensionTransfer(ServerPlayer player) {
        if (!SpaceConstants.isSpace(player.level())) return;

        ServerLevel level = player.serverLevel();
        SpaceGridAddress grid = SpaceGrids.isMainSpace(level)
                ? SpaceGridAddress.ORIGIN
                : SpaceGridLevelFactory.addressOf(player.server, level.dimension());
        if (grid == null) grid = SpaceGridAddress.ORIGIN;
        double y = AstronauticsServerConfig.INSTANCE.planetArrivalYBlocks();
        player.teleportTo(level, 0.0, y, 0.0, player.getYRot(), player.getXRot());
        player.setDeltaMovement(Vec3.ZERO);

        var state = Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID());
        state.setSpacePosition(new SpacePosition(grid, 0.0, y, 0.0));
        state.detachFromShip();
        SpaceGrids.set(player, grid);
        state.saveToPlayer(player);
    }

    public static ServerPlayer changePlayerDimension(ServerPlayer player, ServerLevel destination, Vec3 position) {
        if (player == null || player.isRemoved() || destination == null || position == null
                || !Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
                || player.server != destination.getServer() || !player.server.isSameThread()) {
            return null;
        }
        if (player.serverLevel() == destination) {
            player.teleportTo(destination, position.x, position.y, position.z,
                    player.getYRot(), player.getXRot());
            player.setDeltaMovement(Vec3.ZERO);
            return player;
        }

        boolean stageInSpace = SpaceConstants.isSpace(player.level()) && !SpaceConstants.isSpace(destination);
        ServerLevel source = player.serverLevel();
        double oldX = player.getX();
        double oldY = player.getY();
        double oldZ = player.getZ();
        Vec3 oldMovement = player.getDeltaMovement();
        boolean oldNoGravity = player.isNoGravity();
        SpacePlayerState state = stageInSpace ? Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID()) : null;
        if (state != null && !state.nbtLoaded()) {
            state.loadFromTag(player.getPersistentData().getCompound(SpacePlayerState.PERSISTENT_DATA_KEY));
        }
        SpaceGridAddress oldGrid = stageInSpace ? SpaceGrids.of(player) : null;
        SpacePosition oldSpacePosition = stageInSpace ? SpaceProjection.observerPosition(player) : null;
        UUID oldShipId = state == null ? null : state.shipId();
        SpaceVec3 oldLocalPosition = state == null ? null : state.localPosition();

        if (stageInSpace) {
            preparePlayerForDimensionTransfer(player);
        }
        Entity moved;
        try {
            moved = player.changeDimension(new DimensionTransition(destination, position, Vec3.ZERO,
                    player.getYRot(), player.getXRot(), DimensionTransition.DO_NOTHING));
        } catch (RuntimeException exception) {
            if (stageInSpace && !player.isRemoved()) {
                try {
                    restorePlayerTransferStage(player, source, oldX, oldY, oldZ, oldMovement,
                            oldNoGravity, oldGrid, state, oldSpacePosition, oldShipId, oldLocalPosition);
                } catch (RuntimeException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
            }
            throw exception;
        }
        if (moved instanceof ServerPlayer serverPlayer) return serverPlayer;

        if (stageInSpace && !player.isRemoved()) {
            restorePlayerTransferStage(player, source, oldX, oldY, oldZ, oldMovement,
                    oldNoGravity, oldGrid, state, oldSpacePosition, oldShipId, oldLocalPosition);
        }
        return null;
    }

    private static void restorePlayerTransferStage(ServerPlayer player, ServerLevel source,
                                                   double x, double y, double z, Vec3 movement,
                                                   boolean noGravity, SpaceGridAddress grid,
                                                   SpacePlayerState state, SpacePosition spacePosition,
                                                   UUID shipId, SpaceVec3 localPosition) {
        player.teleportTo(source, x, y, z, player.getYRot(), player.getXRot());
        player.setDeltaMovement(movement);
        player.setNoGravity(noGravity);
        state.setSpacePosition(spacePosition);
        state.setShipId(shipId);
        state.setLocalPosition(localPosition);
        SpaceGrids.set(player, grid);
        state.saveToPlayer(player);
    }

    public static void tick() {
        if (!shuttingDown) DimensionTransferTracking.tick();
    }

    public static boolean transferShip(ServerPlayer trigger, ServerLevel destination,
                                       SpaceVec3 destinationRoot) {
        ServerSubLevel containing = SpaceShipIntegration.findLiveShip(
                trigger, SpaceConstants.SHIP_SEARCH_DISTANCE);
        return containing != null && transferShip(trigger, destination, destinationRoot, containing);
    }

    public static boolean transferShip(ServerPlayer trigger, ServerLevel destination,
                                       SpaceVec3 destinationRoot, ServerSubLevel containing) {
        return transferShip(trigger, destination, destinationRoot, containing, null);
    }

    public static boolean transferShip(ServerPlayer trigger, ServerLevel destination,
                                       SpaceVec3 destinationRoot, ServerSubLevel containing,
                                       SpacePosition logicalDestinationRoot) {
        if (containing == null || containing.isRemoved() || destination == null || destinationRoot == null
                || !Double.isFinite(destinationRoot.x()) || !Double.isFinite(destinationRoot.y())
                || !Double.isFinite(destinationRoot.z())) {
            return false;
        }
        ServerLevel source = containing.getLevel();
        if (source.getServer() != destination.getServer() || !source.getServer().isSameThread()
                || (trigger != null && trigger.level() != source)) {
            return false;
        }
        if (!SpaceGrids.isMainSpace(source)) {
            return transferGroup(trigger, destination, destinationRoot, containing, logicalDestinationRoot);
        }
        return SpaceGrids.within(SpaceGrids.simulationGrid(source, containing),
                () -> transferGroup(trigger, destination, destinationRoot, containing, logicalDestinationRoot));
    }

    private static boolean transferGroup(ServerPlayer trigger, ServerLevel destination,
                                         SpaceVec3 destinationRoot, ServerSubLevel containing,
                                         SpacePosition logicalDestinationRoot) {
        ServerLevel source = containing.getLevel();
        if (shuttingDown || source == destination) return false;

        List<ServerSubLevel> group = SubLevelWarper.getSubLevelGroup(containing);
        if (group.isEmpty()) return false;

        ServerSubLevelContainer sourceContainer = SubLevelContainer.getContainer(source);
        ServerSubLevelContainer destinationContainer = SubLevelContainer.getContainer(destination);
        if (sourceContainer == null || destinationContainer == null) return false;
        for (ServerSubLevel subLevel : group) {
            UUID id = subLevel.getUniqueId();
            if (subLevel.isRemoved() || subLevel.getLevel() != source
                    || sourceContainer.getSubLevel(id) != subLevel
                    || destinationContainer.getSubLevel(id) != null) {
                return false;
            }
        }

        List<DimensionTransferPassengers.Snapshot> passengers =
                DimensionTransferPassengers.snapshot(source, group, trigger, containing);
        Map<UUID, EntityTransferSnapshot> entitySnapshots = new LinkedHashMap<>();
        for (ServerSubLevel subLevel : group) {
            source.getEntities(null, subLevel.boundingBox().toMojang().inflate(1.0))
                    .forEach(entity -> captureEntityTree(entity, entitySnapshots));
        }
        Set<UUID> entityIds = logicalDestinationRoot != null
                && SpaceConstants.SPACE_LEVEL.equals(destination.dimension())
                ? entitySnapshots.keySet() : Set.of();
        Set<UUID> playerIds = new HashSet<>();
        for (DimensionTransferPassengers.Snapshot passenger : passengers) {
            playerIds.add(passenger.player().getUUID());
            PENDING_PLAYER_TRANSFERS.add(passenger.player().getUUID());
        }
        for (ServerSubLevel subLevel : group) TRANSFERRING_SHIPS.add(subLevel.getUniqueId());

        try {
            Vector3d target = new Vector3d(destinationRoot.x(), destinationRoot.y(), destinationRoot.z());
            int transferred;
            if (SpaceConstants.SPACE_LEVEL.equals(destination.dimension())
                    && logicalDestinationRoot != null) {
                Map<UUID, SpacePosition> positions = new HashMap<>();
                Vector3d sourceRoot = new Vector3d(containing.logicalPose().position());
                for (ServerSubLevel subLevel : group) {
                    Vector3d offset = new Vector3d(subLevel.logicalPose().position()).sub(sourceRoot);
                    positions.put(subLevel.getUniqueId(), logicalDestinationRoot.add(
                            new SpaceVec3(offset.x, offset.y, offset.z)));
                }
                transferred = SpaceGridPhysicsPipeline.withTransferPositions(positions, () ->
                        SubLevelWarper.warpConnectedSubLevels(
                                containing, group, destination, target, new Quaterniond()));
            } else {
                transferred = SubLevelWarper.warpConnectedSubLevels(
                        containing, group, destination, target, new Quaterniond());
            }
            if (transferred != group.size()) {
                Astronautics.LOGGER.error("Dimensional Sable transferred {} of {} connected ship sublevels",
                        transferred, group.size());
                boolean cleanedUp = cleanupPartialDestinationCopies(
                        group, source, destination, sourceContainer, destinationContainer, entitySnapshots.values());
                if (!cleanedUp) {
                    if (sourceGroupIsIntact(group, sourceContainer)) {
                        Astronautics.LOGGER.error("could not remove all partial destination copies for ship {}",
                                containing.getUniqueId());
                    } else {
                        Astronautics.LOGGER.error("ship transfer stopped after source changes began for {}",
                                containing.getUniqueId());
                    }
                }
                return false;
            }

            if (!entityIds.isEmpty()) {
                for (UUID entityId : entityIds) {
                    Entity moved = destination.getEntity(entityId);
                    if (moved == null) {
                        moved = destination.getServer().getPlayerList().getPlayer(entityId);
                    }
                    if (moved == null || moved.level() != destination) continue;

                    SpacePosition position = logicalDestinationRoot.add(new SpaceVec3(
                            moved.getX() - target.x,
                            moved.getY() - target.y,
                            moved.getZ() - target.z));
                    SpaceEntityState.set(moved, position);
                    if (moved instanceof ServerPlayer movedPlayer) {
                        var playerState = Astronautics.SPACE_RUNTIME.addPlayer(movedPlayer.getUUID());
                        playerState.setSpacePosition(position);
                        playerState.saveToPlayer(movedPlayer);
                    }
                }
            }

            Set<BlockPos> reservedSeats = new HashSet<>();
            for (DimensionTransferPassengers.Snapshot passenger : passengers) {
                if (!DimensionTransferSeats.isCreateSeat(passenger.vehicle())) continue;
                ServerPlayer movedPlayer = destination.getServer().getPlayerList()
                        .getPlayer(passenger.player().getUUID());
                if (movedPlayer == null || movedPlayer.level() != destination) continue;
                ServerSubLevel destinationShip = destinationContainer.getSubLevel(passenger.subLevelId())
                        instanceof ServerSubLevel serverSubLevel ? serverSubLevel : null;
                if (destinationShip == null || destinationShip.isRemoved()) {
                    throw new IllegalStateException("transferred ship is missing passenger sublevel "
                            + passenger.subLevelId());
                }
                if (DimensionTransferSeats.isValidCreateSeatRide(destination, destinationShip, movedPlayer)) {
                    reservedSeats.add(movedPlayer.getVehicle().blockPosition());
                }
            }

            for (DimensionTransferPassengers.Snapshot passenger : passengers) {
                ServerSubLevel destinationShip = destinationContainer.getSubLevel(passenger.subLevelId())
                        instanceof ServerSubLevel serverSubLevel ? serverSubLevel : null;
                if (destinationShip == null || destinationShip.isRemoved()) {
                    throw new IllegalStateException("transferred ship is missing passenger sublevel "
                            + passenger.subLevelId());
                }

                ServerPlayer movedPlayer = destination.getServer().getPlayerList()
                        .getPlayer(passenger.player().getUUID());
                if (movedPlayer == null) {
                    if (passenger.player().isRemoved()) continue;
                    throw new IllegalStateException("passenger disappeared during ship transfer "
                            + passenger.player().getUUID());
                }
                if (movedPlayer.level() != destination) {
                    Vector3d passengerTarget = new Vector3d(destinationShip.logicalPose().position())
                            .add(passenger.localPosition());
                    ServerPlayer newPlayer = changePlayerDimension(movedPlayer, destination,
                            new Vec3(passengerTarget.x, passengerTarget.y, passengerTarget.z));
                    if (newPlayer == null) {
                        if (movedPlayer.isRemoved()) continue;
                        throw new IllegalStateException("could not move passenger into transferred ship "
                                + passenger.player().getUUID());
                    }
                    movedPlayer = newPlayer;
                }

                var state = Astronautics.SPACE_RUNTIME.addPlayer(movedPlayer.getUUID());
                if (SpaceConstants.SPACE_LEVEL.equals(destination.dimension())
                        && logicalDestinationRoot != null) {
                    SpacePosition position = logicalDestinationRoot.add(new SpaceVec3(
                            movedPlayer.getX() - target.x,
                            movedPlayer.getY() - target.y,
                            movedPlayer.getZ() - target.z));
                    SpaceEntityState.set(movedPlayer, position);
                    state.setSpacePosition(position);
                }
                state.setShipId(destinationShip.getUniqueId());
                Vector3d local = destinationShip.logicalPose().transformPositionInverse(
                        JOMLConversion.toJOML(movedPlayer.position()));
                state.setLocalPosition(new SpaceVec3(local.x, local.y, local.z));
                movedPlayer.setNoGravity(SpaceConstants.isSpace(destination));

                RigidBodyHandle handle = RigidBodyHandle.of(destinationShip);
                if (handle != null && handle.isValid()) {
                    Vector3d velocity = handle.getLinearVelocity(new Vector3d());
                    movedPlayer.setDeltaMovement(new Vec3(velocity.x, velocity.y, velocity.z));
                }
                state.saveToPlayer(movedPlayer);

                if (DimensionTransferSeats.isCreateSeat(passenger.vehicle())
                        && !DimensionTransferSeats.isValidCreateSeatRide(destination, destinationShip, movedPlayer)) {
                    BlockPos seatPosition = passenger.createSeatPlotOffset() == null ? null
                            : DimensionTransferGeometry.destinationSeatPosition(
                                    destinationShip, passenger.createSeatPlotOffset());
                    DimensionTransferSeats.sitOnCreateSeatBlock(destination, destinationShip,
                            seatPosition, movedPlayer, reservedSeats);
                }

                SpaceGrids.syncPlayerPosition(movedPlayer);
            }

            DimensionTransferTracking.schedule(destination, playerIds);
            return true;
        } catch (RuntimeException exception) {
            boolean cleanedUp = cleanupPartialDestinationCopies(
                    group, source, destination, sourceContainer, destinationContainer, entitySnapshots.values());
            Astronautics.LOGGER.error("Dimensional Sable failed to transfer ship {} to {}",
                    containing.getUniqueId(), destination.dimension().location(), exception);
            if (!cleanedUp) {
                if (sourceGroupIsIntact(group, sourceContainer)) {
                    Astronautics.LOGGER.error("could not remove all partial destination copies for ship {}",
                            containing.getUniqueId());
                } else {
                    Astronautics.LOGGER.error("ship transfer failed after source changes began for {}",
                            containing.getUniqueId());
                }
            }
            return false;
        } finally {
            PENDING_PLAYER_TRANSFERS.removeAll(playerIds);
            for (ServerSubLevel subLevel : group) TRANSFERRING_SHIPS.remove(subLevel.getUniqueId());
        }
    }

    private static boolean removePartialDestinationCopies(List<ServerSubLevel> group,
                                                          ServerLevel sourceLevel,
                                                          ServerLevel destinationLevel,
                                                          ServerSubLevelContainer source,
                                                          ServerSubLevelContainer destination,
                                                          Iterable<EntityTransferSnapshot> entities) {
        if (!sourceGroupIsIntact(group, source)) return false;
        if (!restoreEntities(sourceLevel, destinationLevel, entities)) return false;
        for (ServerSubLevel subLevel : group) {
            if (destination.getSubLevel(subLevel.getUniqueId()) instanceof ServerSubLevel copy) {
                destination.removeSubLevel(copy, SubLevelRemovalReason.REMOVED);
            }
        }
        return true;
    }

    private static boolean cleanupPartialDestinationCopies(List<ServerSubLevel> group,
                                                           ServerLevel sourceLevel,
                                                           ServerLevel destinationLevel,
                                                           ServerSubLevelContainer source,
                                                           ServerSubLevelContainer destination,
                                                           Iterable<EntityTransferSnapshot> entities) {
        try {
            return removePartialDestinationCopies(
                    group, sourceLevel, destinationLevel, source, destination, entities);
        } catch (RuntimeException exception) {
            Astronautics.LOGGER.error("failed to clean partial destination ship copies", exception);
            return false;
        }
    }

    private static boolean restoreEntities(ServerLevel source, ServerLevel destination,
                                           Iterable<EntityTransferSnapshot> snapshots) {
        for (EntityTransferSnapshot snapshot : snapshots) {
            Entity entity = destination.getEntity(snapshot.id());
            if (entity == null) entity = source.getEntity(snapshot.id());
            if (entity == null) entity = source.getServer().getPlayerList().getPlayer(snapshot.id());
            if (entity == null || entity.isRemoved()
                    || entity.level() != source && entity.level() != destination) return false;
            if (entity.level() != source) {
                if (entity instanceof ServerPlayer player) {
                    ServerPlayer moved = changePlayerDimension(player, source,
                            new Vec3(snapshot.x(), snapshot.y(), snapshot.z()));
                    if (moved == null) return false;
                    entity = moved;
                } else if (!entity.teleportTo(source, snapshot.x(), snapshot.y(), snapshot.z(),
                        Set.of(), snapshot.yaw(), snapshot.pitch())) {
                    return false;
                }
            }
            entity.setYRot(snapshot.yaw());
            entity.setXRot(snapshot.pitch());
            entity.setDeltaMovement(snapshot.movement());
            entity.setNoGravity(snapshot.noGravity());
            SpaceEntityState.restore(entity, snapshot.spaceState());
            if (entity instanceof ServerPlayer player && snapshot.playerSpaceState() != null) {
                Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID()).restore(snapshot.playerSpaceState());
                if (snapshot.playerSpaceData() == null) {
                    player.getPersistentData().remove(SpacePlayerState.PERSISTENT_DATA_KEY);
                } else {
                    player.getPersistentData().put(SpacePlayerState.PERSISTENT_DATA_KEY,
                            snapshot.playerSpaceData().copy());
                }
            }
        }

        for (EntityTransferSnapshot snapshot : snapshots) {
            if (snapshot.vehicleId() == null) continue;
            Entity passenger = entityInLevel(source, snapshot.id());
            Entity vehicle = entityInLevel(source, snapshot.vehicleId());
            if (passenger == null || vehicle == null) return false;
            if (passenger.getVehicle() != vehicle && !passenger.startRiding(vehicle, true)) return false;
        }
        return true;
    }

    private static Entity entityInLevel(ServerLevel level, UUID id) {
        Entity entity = level.getEntity(id);
        if (entity != null) return entity;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(id);
        return player != null && player.level() == level ? player : null;
    }

    private static void captureEntityTree(Entity entity, Map<UUID, EntityTransferSnapshot> snapshots) {
        UUID id = entity.getUUID();
        if (snapshots.containsKey(id)) return;
        snapshots.put(id, EntityTransferSnapshot.capture(entity));
        for (Entity passenger : entity.getPassengers()) captureEntityTree(passenger, snapshots);
    }

    private record EntityTransferSnapshot(UUID id, UUID vehicleId, double x, double y, double z,
                                          float yaw, float pitch, Vec3 movement, boolean noGravity,
                                          SpaceEntityState.Snapshot spaceState,
                                          SpacePlayerState.Snapshot playerSpaceState,
                                          CompoundTag playerSpaceData) {
        private static EntityTransferSnapshot capture(Entity entity) {
            Entity vehicle = entity.getVehicle();
            SpacePlayerState.Snapshot playerSpaceState = null;
            CompoundTag playerSpaceData = null;
            if (entity instanceof ServerPlayer player) {
                SpacePlayerState state = Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID());
                if (!state.nbtLoaded()) {
                    state.loadFromTag(player.getPersistentData()
                            .getCompound(SpacePlayerState.PERSISTENT_DATA_KEY));
                }
                playerSpaceState = state.snapshot();
                if (player.getPersistentData().contains(SpacePlayerState.PERSISTENT_DATA_KEY)) {
                    playerSpaceData = player.getPersistentData()
                            .getCompound(SpacePlayerState.PERSISTENT_DATA_KEY).copy();
                }
            }
            return new EntityTransferSnapshot(entity.getUUID(), vehicle == null ? null : vehicle.getUUID(),
                    entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), entity.getXRot(),
                    entity.getDeltaMovement(), entity.isNoGravity(), SpaceEntityState.snapshot(entity),
                    playerSpaceState, playerSpaceData);
        }
    }

    private static boolean sourceGroupIsIntact(List<ServerSubLevel> group,
                                               ServerSubLevelContainer source) {
        for (ServerSubLevel subLevel : group) {
            if (source.getSubLevel(subLevel.getUniqueId()) != subLevel) return false;
        }
        return true;
    }
}
