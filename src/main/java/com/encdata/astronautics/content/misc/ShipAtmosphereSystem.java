package com.encdata.astronautics.content.misc;

import com.encdata.astronautics.api.atmosphere.OxygenProvider;
import com.encdata.astronautics.api.atmosphere.OxygenTransferRequest;
import com.encdata.astronautics.api.atmosphere.OxygenRoomState;
import com.encdata.astronautics.content.items.SpaceSuitItem;
import com.encdata.astronautics.registry.AstronauticsDamageSources;
import com.encdata.astronautics.registry.client.AstronauticsParticles;
import com.encdata.astronautics.space.SpaceGrids;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceShipIntegration;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.simulated_team.simulated.content.blocks.docking_connector.DockingConnectorBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class ShipAtmosphereSystem {
    private static final int DISTRIBUTOR_TRANSFER_INTERVAL = 40;
    private static final double GAS_STEP_SECONDS = 1.0 / 20.0;
    private static final double OXYGEN_MOLAR_MASS_KG = 0.0319988;
    private static final double OXYGEN_GAMMA = 1.4;
    private static final double DISCHARGE_COEFFICIENT = 0.8;
    private static final int MAX_LEAK_PARTICLES_PER_TICK = 4;
    private static final Map<UUID, ShipAtmosphereScanner.ShipAtmosphere> ATMOSPHERES = new HashMap<>();
    private static final Map<UUID, Map<Long, ShipAtmosphereScanner.UnitRef>> UNITS = new HashMap<>();
    private static final Set<UUID> DIRTY_SHIPS = new HashSet<>();
    private static final Map<UUID, Docked> DOCKED = new HashMap<>();
    private static List<List<ShipAtmosphereScanner.Compartment>> DOCK_GROUPS = List.of();
    private static boolean DOCK_TOPOLOGY_DIRTY = true;
    private static final Map<Level, Map<Long, OxygenProvider>> WORLD_UNITS = new HashMap<>();
    private static final Map<Level, Map<Long, List<Long>>> WORLD_UNITS_BY_CHUNK = new HashMap<>();
    private static final Map<Level, ShipAtmosphereScanner.ShipAtmosphere> WORLD_ATMOSPHERES = new HashMap<>();
    private static final Set<Level> DIRTY_WORLDS = new HashSet<>();
    private static LivingEntity cachedRoomEntity;
    private static Level cachedRoomLevel;
    private static int cachedRoomTick;
    private static double cachedRoomX;
    private static double cachedRoomY;
    private static double cachedRoomZ;
    private static ShipAtmosphereScanner.Compartment cachedRoom;
    private static boolean hasCachedRoomLookup;

    private record Link(ShipAtmosphereScanner.Compartment room, UUID otherShip, long otherPort) {}

    private record Docked(ServerSubLevel ship, Set<Long> ports, ShipAtmosphereScanner.ShipAtmosphere atmosphere) {}

    private ShipAtmosphereSystem() {}

    public static void clear() {
        ATMOSPHERES.clear();
        UNITS.clear();
        DIRTY_SHIPS.clear();
        DOCKED.clear();
        DOCK_GROUPS = List.of();
        DOCK_TOPOLOGY_DIRTY = true;
        WORLD_UNITS.clear();
        WORLD_UNITS_BY_CHUNK.clear();
        WORLD_ATMOSPHERES.clear();
        DIRTY_WORLDS.clear();
        clearRoomLookupCache();
    }

    public static void removeShip(ServerLevel level, UUID id) {
        clearRoomLookupCache();
        ShipAtmosphereScanner.ShipAtmosphere atmosphere = ATMOSPHERES.remove(id);
        if (atmosphere != null) detach(atmosphere);
        Docked docked = DOCKED.remove(id);
        if (docked != null && docked.atmosphere() != atmosphere) detach(docked.atmosphere());
        UNITS.remove(id);
        DIRTY_SHIPS.remove(id);
        DOCK_TOPOLOGY_DIRTY = true;
        RoomAtmosphereData.get(level).remove(id.toString());
    }

    public static void register(OxygenProvider unit, ServerSubLevel subLevel) {
        Level level = unit.getLevel();
        if (level == null || level.isClientSide || subLevel.isRemoved()) return;
        UUID id = subLevel.getUniqueId();
        Map<Long, ShipAtmosphereScanner.UnitRef> units = UNITS.computeIfAbsent(id, ignored -> new HashMap<>());
        long position = unit.getBlockPos().asLong();
        ShipAtmosphereScanner.UnitRef previous = units.put(
                position, new ShipAtmosphereScanner.UnitRef(unit, subLevel));
        if (previous == null || previous.unit() != unit || previous.subLevel() != subLevel) {
            DIRTY_SHIPS.add(id);
            DOCK_TOPOLOGY_DIRTY = true;
        }
    }

    public static void unregister(OxygenProvider unit) {
        BlockPos position = unit.getBlockPos();
        long key = position.asLong();
        for (var entry : UNITS.entrySet()) {
            Map<Long, ShipAtmosphereScanner.UnitRef> units = entry.getValue();
            ShipAtmosphereScanner.UnitRef ref = units.get(key);
            if (ref == null || ref.unit() != unit) continue;
            units.remove(key);
            DIRTY_SHIPS.add(entry.getKey());
            DOCK_TOPOLOGY_DIRTY = true;
        }

        Level level = unit.getLevel();
        if (level == null) return;
        Map<Long, OxygenProvider> worldUnits = WORLD_UNITS.get(level);
        if (worldUnits != null && worldUnits.get(key) == unit) {
            worldUnits.remove(key);
            removeWorldUnitIndex(level, key, position);
            DIRTY_WORLDS.add(level);
        }
    }

    public static void requestRescan(OxygenProvider unit) {
        Level level = unit.getLevel();
        if (level == null || level.isClientSide) return;
        var subLevel = Sable.HELPER.getContaining(level, unit.getBlockPos());
        if (subLevel instanceof ServerSubLevel serverSubLevel) {
            DIRTY_SHIPS.add(serverSubLevel.getUniqueId());
            DOCK_TOPOLOGY_DIRTY = true;
        }
        else if (WORLD_UNITS.containsKey(level)) DIRTY_WORLDS.add(level);
    }

    public static void registerWorld(OxygenProvider unit) {
        Level level = unit.getLevel();
        if (level == null || level.isClientSide) return;
        Map<Long, OxygenProvider> units = WORLD_UNITS.computeIfAbsent(
                level, ignored -> new HashMap<>());
        Long position = unit.getBlockPos().asLong();
        if (units.put(position, unit) != unit) {
            List<Long> positions = WORLD_UNITS_BY_CHUNK.computeIfAbsent(level, ignored -> new HashMap<>())
                    .computeIfAbsent(chunkKey(unit.getBlockPos()), ignored -> new ArrayList<>());
            if (!positions.contains(position)) positions.add(position);
            DIRTY_WORLDS.add(level);
        }
    }

    public static void invalidate(Level level, BlockPos pos) {
        if (level.isClientSide) return;
        var subLevel = Sable.HELPER.getContaining(level, pos);
        if (subLevel instanceof ServerSubLevel ship) {
            UUID id = ship.getUniqueId();
            if (UNITS.containsKey(id) || DOCKED.containsKey(id)) {
                DIRTY_SHIPS.add(id);
                DOCK_TOPOLOGY_DIRTY = true;
            }
        } else {
            markWorldDirtyNear(level, pos);
        }
    }

    public static void invalidateDockTopology() {
        DOCK_TOPOLOGY_DIRTY = true;
        clearRoomLookupCache();
    }

    public static boolean hasPoweredDistributorNear(Level level, BlockPos center, int radius) {
        Map<Long, OxygenProvider> units = WORLD_UNITS.get(level);
        if (units == null || units.isEmpty()) return false;

        int minX = center.getX() - radius;
        int maxX = center.getX() + radius;
        int minY = center.getY() - radius;
        int maxY = center.getY() + radius;
        int minZ = center.getZ() - radius;
        int maxZ = center.getZ() + radius;
        if (units.size() < 81) {
            for (OxygenProvider unit : units.values()) {
                if (isPoweredDistributorInBounds(unit, level, minX, maxX, minY, maxY, minZ, maxZ)) return true;
            }
            return false;
        }

        Map<Long, List<Long>> unitsByChunk = WORLD_UNITS_BY_CHUNK.get(level);
        if (unitsByChunk == null) return false;
        int minChunkX = Math.floorDiv(minX, 16);
        int maxChunkX = Math.floorDiv(maxX, 16);
        int minChunkZ = Math.floorDiv(minZ, 16);
        int maxChunkZ = Math.floorDiv(maxZ, 16);
        for (int x = minChunkX; x <= maxChunkX; x++) {
            for (int z = minChunkZ; z <= maxChunkZ; z++) {
                List<Long> candidates = unitsByChunk.get(ChunkPos.asLong(x, z));
                if (candidates == null) continue;
                for (long position : candidates) {
                    OxygenProvider unit = units.get(position);
                    if (isPoweredDistributorInBounds(unit, level, minX, maxX, minY, maxY, minZ, maxZ)) return true;
                }
            }
        }
        return false;
    }

    private static boolean isPoweredDistributorInBounds(OxygenProvider unit, Level level,
                                                        int minX, int maxX, int minY, int maxY,
                                                        int minZ, int maxZ) {
        if (unit == null || unit.getLevel() != level || unit.isRemoved() || !unit.isPowered()
                || !unit.hasAvailableOxygen()) return false;
        BlockPos pos = unit.getBlockPos();
        return pos.getX() >= minX && pos.getX() <= maxX
                && pos.getY() >= minY && pos.getY() <= maxY
                && pos.getZ() >= minZ && pos.getZ() <= maxZ;
    }

    public static void onWorldChunkLoaded(Level level, ChunkPos chunkPos) {
        if (level.isClientSide) return;
        Map<Long, OxygenProvider> units = WORLD_UNITS.get(level);
        Map<Long, List<Long>> unitsByChunk = WORLD_UNITS_BY_CHUNK.get(level);
        if (units == null || unitsByChunk == null) return;
        if (units.size() < 81) {
            for (OxygenProvider unit : units.values()) {
                ChunkPos unitChunk = new ChunkPos(unit.getBlockPos());
                if (Math.abs(unitChunk.x - chunkPos.x) <= 4 && Math.abs(unitChunk.z - chunkPos.z) <= 4) {
                    DIRTY_WORLDS.add(level);
                    return;
                }
            }
            return;
        }
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                if (unitsByChunk.containsKey(ChunkPos.asLong(chunkPos.x + x, chunkPos.z + z))) {
                    DIRTY_WORLDS.add(level);
                    return;
                }
            }
        }
    }

    public static void clearWorld(Level level) {
        WORLD_UNITS.remove(level);
        WORLD_UNITS_BY_CHUNK.remove(level);
        WORLD_ATMOSPHERES.remove(level);
        DIRTY_WORLDS.remove(level);
        if (cachedRoomLevel == level) clearRoomLookupCache();
    }

    public static void tickAll(long gameTime) {
        removeInactiveUnits();
        updateAtmospheres(gameTime);
        removeInactiveWorldUnits();
        updateWorldAtmospheres(gameTime);
        ATMOSPHERES.entrySet().removeIf(entry -> {
            if (UNITS.containsKey(entry.getKey())) return false;
            detach(entry.getValue());
            DOCK_TOPOLOGY_DIRTY = true;
            return true;
        });
        shareThroughDocks(gameTime);
        trackAtmospheres();
        DIRTY_SHIPS.removeIf(id -> !UNITS.containsKey(id) && !DOCKED.containsKey(id));
    }

    private static void shareThroughDocks(long gameTime) {
        if (DOCK_TOPOLOGY_DIRTY || gameTime % 20 == 0) rebuildDockTopology();

        for (var entry : DOCKED.entrySet()) {
            Docked docked = entry.getValue();
            for (ShipAtmosphereScanner.Compartment room : docked.atmosphere().rooms()) {
                ventToVacuum(room, room.ship == null ? null : room.ship.getLevel(), gameTime);
            }
        }
        for (List<ShipAtmosphereScanner.Compartment> group : DOCK_GROUPS) equalize(group);
    }

    private static void rebuildDockTopology() {
        List<Link> links = new ArrayList<>();
        Map<UUID, ServerSubLevel> dockedShips = new HashMap<>();
        Map<UUID, Set<Long>> dockedPorts = new HashMap<>();
        for (var entry : ATMOSPHERES.entrySet()) {
            ServerSubLevel ship = UNITS.get(entry.getKey()).values().iterator().next().subLevel();
            for (ShipAtmosphereScanner.Compartment room : entry.getValue().rooms()) {
                for (long port : room.ports) {
                    if (!(ship.getLevel().getBlockEntity(BlockPos.of(port)) instanceof DockingConnectorBlockEntity connector)
                            || !connector.isLocked()) {
                        continue;
                    }
                    DockingConnectorBlockEntity other = connector.getOtherConnector();
                    if (other == null || !(Sable.HELPER.getContaining(ship.getLevel(), other.getBlockPos())
                            instanceof ServerSubLevel otherShip) || otherShip == ship || otherShip.isRemoved()) {
                        continue;
                    }
                    long otherPort = other.getBlockPos().asLong();
                    links.add(new Link(room, otherShip.getUniqueId(), otherPort));
                    if (!UNITS.containsKey(otherShip.getUniqueId())) {
                        dockedShips.put(otherShip.getUniqueId(), otherShip);
                        dockedPorts.computeIfAbsent(otherShip.getUniqueId(), id -> new HashSet<>()).add(otherPort);
                    }
                }
            }
        }

        DOCKED.entrySet().removeIf(entry -> {
            if (dockedShips.containsKey(entry.getKey())) return false;
            if (ATMOSPHERES.get(entry.getKey()) != entry.getValue().atmosphere()) detach(entry.getValue().atmosphere());
            return true;
        });
        for (var entry : dockedShips.entrySet()) {
            UUID id = entry.getKey();
            Set<Long> ports = dockedPorts.get(id);
            Docked previous = DOCKED.get(id);
            if (DIRTY_SHIPS.remove(id) || previous == null || !previous.ports().equals(ports)) {
                DOCK_TOPOLOGY_DIRTY = true;
                ShipAtmosphereScanner.ShipAtmosphere atmosphere = ShipAtmosphereScanner.scanFromPorts(
                        entry.getValue(), ports, savedShip(entry.getValue(), id,
                                previous == null ? null : previous.atmosphere()));
                DOCKED.put(id, new Docked(entry.getValue(), ports, atmosphere));
            }
        }

        Map<ShipAtmosphereScanner.Compartment, ShipAtmosphereScanner.Compartment> groups = new HashMap<>();
        for (Link link : links) {
            ShipAtmosphereScanner.ShipAtmosphere other = atmosphereOf(link.otherShip());
            ShipAtmosphereScanner.Compartment otherRoom = other == null ? null : other.roomWithPort(link.otherPort());
            if (otherRoom != null && otherRoom != link.room()) union(groups, link.room(), otherRoom);
        }
        Map<ShipAtmosphereScanner.Compartment, List<ShipAtmosphereScanner.Compartment>> members = new HashMap<>();
        for (ShipAtmosphereScanner.Compartment room : new ArrayList<>(groups.keySet())) {
            members.computeIfAbsent(root(groups, room), key -> new ArrayList<>()).add(room);
        }
        DOCK_GROUPS = new ArrayList<>(members.values());
        DOCK_TOPOLOGY_DIRTY = false;
    }

    private static void union(Map<ShipAtmosphereScanner.Compartment, ShipAtmosphereScanner.Compartment> groups,
                              ShipAtmosphereScanner.Compartment a, ShipAtmosphereScanner.Compartment b) {
        groups.put(root(groups, a), root(groups, b));
    }

    private static ShipAtmosphereScanner.Compartment root(
            Map<ShipAtmosphereScanner.Compartment, ShipAtmosphereScanner.Compartment> groups,
            ShipAtmosphereScanner.Compartment room) {
        ShipAtmosphereScanner.Compartment parent = groups.putIfAbsent(room, room);
        while (parent != null && parent != room) {
            room = parent;
            parent = groups.get(room);
        }
        return room;
    }

    private static void equalize(List<ShipAtmosphereScanner.Compartment> group) {
        double oxygen = 0.0;
        double capacity = 0.0;
        for (ShipAtmosphereScanner.Compartment room : group) {
            oxygen += room.oxygenMoles;
            capacity += room.freeVolumeM3;
        }
        for (ShipAtmosphereScanner.Compartment room : group) {
            room.setOxygenMoles(capacity > 0.0 ? oxygen * room.freeVolumeM3 / capacity : 0.0);
        }
    }

    private static void trackAtmospheres() {
        for (var entry : ATMOSPHERES.entrySet()) {
            Map<Long, ShipAtmosphereScanner.UnitRef> units = UNITS.get(entry.getKey());
            if (units == null || units.isEmpty()) continue;
            ServerSubLevel ship = units.values().iterator().next().subLevel();
            RoomAtmosphereData.get((ServerLevel) ship.getLevel()).track(
                    entry.getKey().toString(), entry.getValue());
        }
        for (var entry : DOCKED.entrySet()) {
            Docked docked = entry.getValue();
            RoomAtmosphereData.get((ServerLevel) docked.ship().getLevel()).track(
                    entry.getKey().toString(), docked.atmosphere());
        }
        for (var entry : WORLD_ATMOSPHERES.entrySet()) {
            if (entry.getKey() instanceof ServerLevel level) {
                RoomAtmosphereData.get(level).track(
                        level.dimension().location().toString(), entry.getValue());
            }
        }
    }

    private static ShipAtmosphereScanner.ShipAtmosphere atmosphereOf(UUID ship) {
        ShipAtmosphereScanner.ShipAtmosphere atmosphere = ATMOSPHERES.get(ship);
        if (atmosphere != null) return atmosphere;
        Docked docked = DOCKED.get(ship);
        return docked == null ? null : docked.atmosphere();
    }

    private static ShipAtmosphereScanner.ShipAtmosphere savedShip(ServerSubLevel ship, UUID id,
                                                                  ShipAtmosphereScanner.ShipAtmosphere current) {
        return current != null ? current : RoomAtmosphereData.get((ServerLevel) ship.getLevel()).get(id.toString());
    }

    private static void detach(ShipAtmosphereScanner.ShipAtmosphere atmosphere) {
        for (var room : atmosphere.rooms()) room.ship = null;
    }

    private static void removeInactiveUnits() {
        var ships = UNITS.entrySet().iterator();
        while (ships.hasNext()) {
            Map<Long, ShipAtmosphereScanner.UnitRef> units = ships.next().getValue();
            var refs = units.values().iterator();
            while (refs.hasNext()) {
                ShipAtmosphereScanner.UnitRef ref = refs.next();
                if (ref.unit().getLevel() == null || ref.unit().isRemoved() || ref.subLevel().isRemoved()) {
                    refs.remove();
                }
            }
            if (units.isEmpty()) {
                ships.remove();
                DOCK_TOPOLOGY_DIRTY = true;
            }
        }
    }

    private static void updateAtmospheres(long gameTime) {
        for (var entry : UNITS.entrySet()) {
            UUID id = entry.getKey();
            Map<Long, ShipAtmosphereScanner.UnitRef> refs = entry.getValue();
            ServerSubLevel ship = refs.values().iterator().next().subLevel();
            ShipAtmosphereScanner.ShipAtmosphere previous = ATMOSPHERES.get(id);
            boolean rescan = DIRTY_SHIPS.remove(id) || previous == null;
            if (rescan) DOCK_TOPOLOGY_DIRTY = true;
            ShipAtmosphereScanner.ShipAtmosphere atmosphere = rescan
                    ? ShipAtmosphereScanner.scanRooms(refs, savedShip(ship, id, previous))
                    : previous;
            ATMOSPHERES.put(id, atmosphere);
            for (ShipAtmosphereScanner.Compartment room : atmosphere.rooms()) {
                updateShipCompartmentOxygen(room, refs, gameTime);
            }
        }
    }

    private static void removeInactiveWorldUnits() {
        var worlds = WORLD_UNITS.entrySet().iterator();
        while (worlds.hasNext()) {
            var world = worlds.next();
            Level level = world.getKey();
            var units = world.getValue();
            var unitIterator = units.entrySet().iterator();
            while (unitIterator.hasNext()) {
                var entry = unitIterator.next();
                OxygenProvider unit = entry.getValue();
                if (unit.getLevel() == level && !unit.isRemoved()) continue;
                unitIterator.remove();
                removeWorldUnitIndex(level, entry.getKey(), unit.getBlockPos());
            }
            if (units.isEmpty()) {
                WORLD_UNITS_BY_CHUNK.remove(level);
                WORLD_ATMOSPHERES.remove(level);
                DIRTY_WORLDS.remove(level);
                worlds.remove();
            }
        }
    }

    private static void updateWorldAtmospheres(long gameTime) {
        for (var entry : WORLD_UNITS.entrySet()) {
            Level level = entry.getKey();
            Map<Long, OxygenProvider> units = entry.getValue();
            ShipAtmosphereScanner.ShipAtmosphere atmosphere = WORLD_ATMOSPHERES.get(level);
            if (DIRTY_WORLDS.remove(level) || atmosphere == null) {
                if (atmosphere == null) atmosphere = RoomAtmosphereData.get((ServerLevel) level)
                        .get(level.dimension().location().toString());
                atmosphere = ShipAtmosphereScanner.scanWorldRooms(level, units, atmosphere);
                WORLD_ATMOSPHERES.put(level, atmosphere);
            }
            for (ShipAtmosphereScanner.Compartment room : atmosphere.rooms()) {
                updateWorldCompartmentOxygen(room, units, level, gameTime);
            }
        }
    }

    private static void markWorldDirtyNear(Level level, BlockPos changedPos) {
        Map<Long, OxygenProvider> units = WORLD_UNITS.get(level);
        if (units == null || DIRTY_WORLDS.contains(level)) return;
        var atmosphere = WORLD_ATMOSPHERES.get(level);
        if (atmosphere != null) {
            if (atmosphere.roomAt(changedPos) != null) {
                DIRTY_WORLDS.add(level);
                return;
            }
            for (Direction direction : Direction.values()) {
                if (atmosphere.roomAt(changedPos.relative(direction)) != null) {
                    DIRTY_WORLDS.add(level);
                    return;
                }
            }
        }
        if (units.size() < 81) {
            for (OxygenProvider unit : units.values()) {
                BlockPos unitPos = unit.getBlockPos();
                if (Math.abs(unitPos.getX() - changedPos.getX()) <= 64
                        && Math.abs(unitPos.getY() - changedPos.getY()) <= 64
                        && Math.abs(unitPos.getZ() - changedPos.getZ()) <= 64) {
                    DIRTY_WORLDS.add(level);
                    return;
                }
            }
            return;
        }
        Map<Long, List<Long>> unitsByChunk = WORLD_UNITS_BY_CHUNK.get(level);
        if (unitsByChunk == null) return;
        ChunkPos changedChunk = new ChunkPos(changedPos);
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                List<Long> candidates = unitsByChunk.get(ChunkPos.asLong(changedChunk.x + x, changedChunk.z + z));
                if (candidates == null) continue;
                for (long candidate : candidates) {
                    BlockPos unitPos = BlockPos.of(candidate);
                    if (Math.abs(unitPos.getX() - changedPos.getX()) <= 64
                            && Math.abs(unitPos.getY() - changedPos.getY()) <= 64
                            && Math.abs(unitPos.getZ() - changedPos.getZ()) <= 64) {
                        DIRTY_WORLDS.add(level);
                        return;
                    }
                }
            }
        }
    }

    private static long chunkKey(BlockPos position) {
        return new ChunkPos(position).toLong();
    }

    private static void removeWorldUnitIndex(Level level, long position, BlockPos blockPos) {
        Map<Long, List<Long>> unitsByChunk = WORLD_UNITS_BY_CHUNK.get(level);
        if (unitsByChunk == null) return;
        long chunk = chunkKey(blockPos);
        List<Long> positions = unitsByChunk.get(chunk);
        if (positions == null) return;
        positions.remove(Long.valueOf(position));
        if (positions.isEmpty()) unitsByChunk.remove(chunk);
        if (unitsByChunk.isEmpty()) WORLD_UNITS_BY_CHUNK.remove(level);
    }

    private static void updateShipCompartmentOxygen(ShipAtmosphereScanner.Compartment room,
                                                    Map<Long, ShipAtmosphereScanner.UnitRef> refs,
                                                    long gameTime) {
        Level level = room.ship == null ? null : room.ship.getLevel();
        updateCompartmentOxygen(room, position -> {
            ShipAtmosphereScanner.UnitRef ref = refs.get(position);
            return ref == null ? null : ref.unit();
        }, level, gameTime);
    }

    private static void updateWorldCompartmentOxygen(ShipAtmosphereScanner.Compartment room,
                                                     Map<Long, OxygenProvider> distributors,
                                                     Level level, long gameTime) {
        updateCompartmentOxygen(room, distributors::get, level, gameTime);
    }

    private static void updateCompartmentOxygen(ShipAtmosphereScanner.Compartment room,
                                                java.util.function.LongFunction<OxygenProvider> distributorAt,
                                                Level level, long gameTime) {
        if (!room.sealed) {
            ventToVacuum(room, level, gameTime);
            if (room.vents.isEmpty()) return;
        }
        double required = Math.max(0.0, room.targetOxygenMoles() - room.oxygenMoles);
        for (long distributorPos : room.distributors) {
            if (required <= 0.0) break;
            OxygenProvider distributor = distributorAt.apply(distributorPos);
            if (distributor == null || !distributor.isPowered()) continue;

            double flowRate = OxygenStorage.MOLES_PER_UNIT / DISTRIBUTOR_TRANSFER_INTERVAL;
            OxygenTransferRequest request = new OxygenTransferRequest(required, flowRate);
            double transferred = distributor.supplyOxygen(request).transferredMoles();
            if (!Double.isFinite(transferred) || transferred < 0.0
                    || transferred > request.maximumTransferMoles()) {
                throw new IllegalStateException("oxygen provider " + distributor.getClass().getName()
                        + " at " + distributor.getBlockPos() + " returned invalid transfer amount " + transferred);
            }
            room.setOxygenMoles(room.oxygenMoles + transferred);
            required -= transferred;
        }
    }

    private static void ventToVacuum(ShipAtmosphereScanner.Compartment room, Level level, long gameTime) {
        double pressure = room.oxygenPartialPressurePa();
        if (pressure <= 0.0 || room.vents.isEmpty()) return;

        if (level instanceof ServerLevel serverLevel) {
            emitLeakClouds(serverLevel, room, pressure, gameTime);
        }

        double molarFlowPerPascal = 0.0;
        for (ShipAtmosphereScanner.Vent vent : room.vents) {
            molarFlowPerPascal += molarFlowPerPascal(vent);
        }
        double decayRate = molarFlowPerPascal
                * OxygenStorage.GAS_CONSTANT * OxygenStorage.ROOM_TEMPERATURE_K / room.freeVolumeM3;
        room.setOxygenMoles(room.oxygenMoles * Math.exp(-decayRate * GAS_STEP_SECONDS));
    }

    private static void emitLeakClouds(ServerLevel level, ShipAtmosphereScanner.Compartment room,
                                       double pressure, long gameTime) {
        if (pressure < 500.0) return;
        ServerSubLevel ship = room.ship;
        SimpleParticleType particle = AstronauticsParticles.LEAK_CLOUD.get();
        int count = Math.min(room.vents.size(), MAX_LEAK_PARTICLES_PER_TICK);
        int start = (int) ((gameTime * MAX_LEAK_PARTICLES_PER_TICK) % room.vents.size());
        for (int i = 0; i < count; i++) {
            ShipAtmosphereScanner.Vent vent = room.vents.get((start + i) % room.vents.size());
            Direction direction = vent.direction();
            Vec3 faceCenter = Vec3.atCenterOf(vent.position())
                    .add(Vec3.atLowerCornerOf(direction.getNormal()).scale(0.38));
            int gridIndex = (int) Math.floorMod(gameTime + i * 7L, 25L);
            double across = (gridIndex % 5 - 2) * 0.2;
            double up = (gridIndex / 5 - 2) * 0.2;
            Vec3 at = switch (direction.getAxis()) {
                case X -> faceCenter.add(0.0, up, across);
                case Y -> faceCenter.add(across, 0.0, up);
                case Z -> faceCenter.add(across, up, 0.0);
            };
            Vec3 velocity = Vec3.atLowerCornerOf(direction.getNormal()).scale(0.2)
                    .add((level.random.nextDouble() - 0.5) * 0.04,
                            (level.random.nextDouble() - 0.5) * 0.04,
                            (level.random.nextDouble() - 0.5) * 0.04);
            Vec3 worldAt = ship == null || ship.isRemoved() ? at
                    : Sable.HELPER.projectOutOfSubLevel(level, at);
            for (ServerPlayer player : level.players()) {
                if (player.position().distanceToSqr(worldAt) > 64.0 * 64.0) continue;
                level.sendParticles(player, particle, true, at.x, at.y, at.z, 0,
                        velocity.x, velocity.y, velocity.z, 1.0);
            }
        }
    }

    private static double molarFlowPerPascal(ShipAtmosphereScanner.Vent vent) {
        double specificGasConstant = OxygenStorage.GAS_CONSTANT / OXYGEN_MOLAR_MASS_KG;
        double chokedFactor = Math.pow(2.0 / (OXYGEN_GAMMA + 1.0),
                (OXYGEN_GAMMA + 1.0) / (2.0 * (OXYGEN_GAMMA - 1.0)));
        return DISCHARGE_COEFFICIENT * vent.area()
                * Math.sqrt(OXYGEN_GAMMA / (specificGasConstant
                    * OxygenStorage.ROOM_TEMPERATURE_K)) * chokedFactor
                / OXYGEN_MOLAR_MASS_KG;
    }

    public static void tickPlayer(Player player) {
        tickLivingEntity(player);
    }

    public static void tickLivingEntity(LivingEntity entity) {
        if (entity.level().isClientSide) return;
        ShipAtmosphereScanner.Compartment room = roomFor(entity);
        boolean ambientOxygen = hasAmbientOxygen(entity);
        if (room == null || ambientOxygen && !room.sealed) {
            if (!ambientOxygen && !SpaceSuitItem.consumeBreathableAir(entity)
                    && (entity.tickCount & 1) == 0) {
                entity.hurt(AstronauticsDamageSources.vacuum(entity.level()), 2.0F);
            }
            return;
        }
        if (room != null) applyAirflow(entity, room);
        if (room.oxygenPartialPressurePa()
                < ShipAtmosphereScanner.Compartment.BREATHABLE_OXYGEN_PRESSURE_PA) {
            if (SpaceSuitItem.consumeBreathableAir(entity)) return;
            if ((entity.tickCount & 1) == 0) entity.hurt(AstronauticsDamageSources.vacuum(entity.level()), 2.0F);
            return;
        }
        room.setOxygenMoles(Math.max(0.0, room.oxygenMoles
                - OxygenStorage.BREATHING_MOLES_PER_SECOND * GAS_STEP_SECONDS));
    }

    public static boolean canBreathe(Player player) {
        ShipAtmosphereScanner.Compartment room = roomFor(player);
        if (room != null && room.oxygenPartialPressurePa()
                >= ShipAtmosphereScanner.Compartment.BREATHABLE_OXYGEN_PRESSURE_PA) return true;
        if (room != null && room.sealed) return false;
        if (hasAmbientOxygen(player)) return true;
        if (!SpaceSuitItem.hasSealedSuit(player)) return false;
        return player.getAbilities().instabuild || OxygenStorage.get(
                player.getItemBySlot(EquipmentSlot.CHEST)) > 0;
    }

    public static boolean isInPressurizedRoom(LivingEntity entity) {
        ShipAtmosphereScanner.Compartment room = roomFor(entity);
        return room != null && room.oxygenPartialPressurePa()
                >= ShipAtmosphereScanner.Compartment.BREATHABLE_OXYGEN_PRESSURE_PA;
    }

    public static Optional<OxygenRoomState> oxygenAt(LivingEntity entity) {
        ShipAtmosphereScanner.Compartment room = roomFor(entity);
        return oxygenState(room);
    }

    public static Optional<OxygenRoomState> oxygenAt(Level level, BlockPos position) {
        var subLevel = Sable.HELPER.getContaining(level, position);
        ShipAtmosphereScanner.Compartment room;
        if (subLevel instanceof ServerSubLevel ship) {
            ShipAtmosphereScanner.ShipAtmosphere atmosphere = atmosphereOf(ship.getUniqueId());
            room = atmosphere == null ? null : atmosphere.roomAt(position);
        } else {
            ShipAtmosphereScanner.ShipAtmosphere atmosphere = WORLD_ATMOSPHERES.get(level);
            room = atmosphere == null ? null : atmosphere.roomAt(position);
        }
        return oxygenState(room);
    }

    private static Optional<OxygenRoomState> oxygenState(ShipAtmosphereScanner.Compartment room) {
        return room == null ? Optional.empty() : Optional.of(new OxygenRoomState(
                room.oxygenMoles, room.oxygenPartialPressurePa(), room.freeVolumeM3,
                room.targetOxygenMoles(), room.sealed, !room.vents.isEmpty()));
    }

    public static boolean isInManagedRoom(LivingEntity entity) {
        ShipAtmosphereScanner.Compartment room = roomFor(entity);
        return room != null && room.sealed;
    }

    private static void applyAirflow(Entity entity, ShipAtmosphereScanner.Compartment room) {
        double pressure = room.oxygenPartialPressurePa();
        if (pressure <= 0.0 || room.vents.isEmpty()) return;

        double density = pressure * OXYGEN_MOLAR_MASS_KG
                / (OxygenStorage.GAS_CONSTANT * OxygenStorage.ROOM_TEMPERATURE_K);
        double specificGasConstant = OxygenStorage.GAS_CONSTANT
                / OXYGEN_MOLAR_MASS_KG;
        double soundSpeed = Math.sqrt(OXYGEN_GAMMA * specificGasConstant
                * OxygenStorage.ROOM_TEMPERATURE_K);
        ServerSubLevel ship = room.ship;
        Vec3 offset = ship == null ? Vec3.ZERO : SpaceGrids.shipOffset(entity, ship);
        if (offset == null) return;

        Vec3 entityCenter = entity.getBoundingBox().getCenter();
        Vec3 totalPush = Vec3.ZERO;
        for (ShipAtmosphereScanner.Vent vent : room.vents) {
            Vector3d localPosition = new Vector3d(vent.position().getX() + 0.5 + vent.direction().getStepX() * 0.5,
                    vent.position().getY() + 0.5 + vent.direction().getStepY() * 0.5,
                    vent.position().getZ() + 0.5 + vent.direction().getStepZ() * 0.5);
            Vec3 ventPosition;
            if (ship == null) {
                ventPosition = new Vec3(localPosition.x, localPosition.y, localPosition.z);
            } else {
                Vector3d worldPosition = ship.logicalPose().transformPosition(localPosition, new Vector3d());
                ventPosition = new Vec3(worldPosition.x - offset.x, worldPosition.y - offset.y,
                        worldPosition.z - offset.z);
            }

            Vec3 towardVent = ventPosition.subtract(entityCenter);
            double distance = towardVent.length();
            if (distance > 8.0 || distance < 1.0e-4) continue;
            double massFlow = molarFlowPerPascal(vent) * pressure * OXYGEN_MOLAR_MASS_KG;
            double volumetricFlow = massFlow / density;
            double apertureRadius = Math.sqrt(vent.area() / Math.PI);
            double flowRadius = Math.max(distance, apertureRadius);
            double airflowSpeed = Math.min(soundSpeed,
                    volumetricFlow / (2.0 * Math.PI * flowRadius * flowRadius));
            double exposedArea = Math.max(0.1, entity.getBbWidth() * entity.getBbHeight());
            double force = 0.5 * density * airflowSpeed * airflowSpeed * exposedArea;
            double entityVolume = entity.getBbWidth() * entity.getBbWidth() * entity.getBbHeight();
            double effectiveMass = Math.max(0.1, entityVolume * 70.0 / (0.6 * 0.6 * 1.8));
            double acceleration = force / effectiveMass;
            double velocityChange = acceleration * GAS_STEP_SECONDS;
            totalPush = totalPush.add(towardVent.normalize().scale(velocityChange));
        }
        if (totalPush.lengthSqr() > 0.0) {
            if (totalPush.length() > 0.25) totalPush = totalPush.normalize().scale(0.25);
            entity.push(totalPush.x, totalPush.y, totalPush.z);
            entity.hurtMarked = true;
        }
    }

    public static boolean hasAmbientOxygen(Entity entity) {
        Level level = entity.level();
        return !SpaceConstants.isSpace(level) && SpaceCatalog.hasOxygen(level.dimension());
    }

    private static ShipAtmosphereScanner.Compartment roomFor(LivingEntity entity) {
        Level level = entity.level();
        double x = entity.getX();
        double y = entity.getY();
        double z = entity.getZ();
        if (hasCachedRoomLookup && cachedRoomEntity == entity && cachedRoomLevel == level
                && cachedRoomTick == entity.tickCount && cachedRoomX == x
                && cachedRoomY == y && cachedRoomZ == z) {
            return cachedRoom;
        }

        ShipAtmosphereScanner.Compartment room = findRoom(entity);
        cachedRoomEntity = entity;
        cachedRoomLevel = level;
        cachedRoomTick = entity.tickCount;
        cachedRoomX = x;
        cachedRoomY = y;
        cachedRoomZ = z;
        cachedRoom = room;
        hasCachedRoomLookup = true;
        return room;
    }

    private static ShipAtmosphereScanner.Compartment findRoom(LivingEntity entity) {
        ServerSubLevel direct = SpaceShipIntegration.containing(entity) instanceof ServerSubLevel ship
                ? ship : null;
        if (direct != null) {
            ShipAtmosphereScanner.Compartment room = roomAt(entity, direct);
            if (room != null) return room;
        }
        if (SpaceConstants.isSpace(entity.level()) || direct != null) {
            for (var entry : UNITS.entrySet()) {
                if (direct != null && entry.getKey().equals(direct.getUniqueId())) continue;
                ServerSubLevel ship = entry.getValue().values().iterator().next().subLevel();
                if (ship.getLevel() != entity.level()) continue;
                ShipAtmosphereScanner.Compartment room = roomAt(entity, ship);
                if (room != null) return room;
            }
            for (var entry : DOCKED.entrySet()) {
                if (direct != null && entry.getKey().equals(direct.getUniqueId())) continue;
                ServerSubLevel ship = entry.getValue().ship();
                if (ship.getLevel() != entity.level()) continue;
                ShipAtmosphereScanner.Compartment room = roomAt(entity, ship);
                if (room != null) return room;
            }
        }
        ShipAtmosphereScanner.ShipAtmosphere worldAtmosphere = WORLD_ATMOSPHERES.get(entity.level());
        if (worldAtmosphere != null) {
            double[] heights = {entity.getBbHeight() * 0.5, 0.0, entity.getEyeHeight()};
            for (double height : heights) {
                BlockPos pos = BlockPos.containing(entity.getX(), entity.getY() + height, entity.getZ());
                ShipAtmosphereScanner.Compartment room = worldAtmosphere.roomAt(pos);
                if (room != null) return room;
            }
        }
        return null;
    }

    private static void clearRoomLookupCache() {
        cachedRoomEntity = null;
        cachedRoomLevel = null;
        cachedRoom = null;
        hasCachedRoomLookup = false;
    }

    private static ShipAtmosphereScanner.Compartment roomAt(LivingEntity entity, ServerSubLevel subLevel) {
        if (subLevel.getLevel() != entity.level() || subLevel.isRemoved()) return null;
        ShipAtmosphereScanner.ShipAtmosphere atmosphere = atmosphereOf(subLevel.getUniqueId());
        if (atmosphere == null) return null;
        Vec3 offset = SpaceGrids.shipOffset(entity, subLevel);
        if (offset == null) return null;
        double[] heights = {entity.getBbHeight() * 0.5, 0.0, entity.getEyeHeight()};
        for (double height : heights) {
            Vector3d localPosition = new Vector3d(entity.getX() + offset.x, entity.getY() + offset.y + height,
                    entity.getZ() + offset.z);
            subLevel.logicalPose().transformPositionInverse(localPosition);
            ShipAtmosphereScanner.Compartment room = atmosphere.roomAt(
                    BlockPos.containing(localPosition.x, localPosition.y, localPosition.z));
            if (room != null) return room;
        }
        return null;
    }
}
