package com.encdata.astronautics.content.misc;

import com.encdata.astronautics.content.blocks.atmospheric_control.AtmosphericControlUnitBlockEntity;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceCatalog;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.simulated_team.simulated.content.blocks.docking_connector.DockingConnectorBlock;
import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class ShipAtmosphereScanner {
    private static final int MAX_SCAN_CELLS_PER_SHIP = 131_072;
    private static final int ROOM_INDEX_THRESHOLD = 8;
    private static final AirTopology EMPTY_AIR = AirTopology.fullAir();

    private ShipAtmosphereScanner() {}

    static ShipAtmosphere scanRooms(Map<Long, UnitRef> units, ShipAtmosphere previous) {
        List<Seed> seeds = new ArrayList<>();
        ServerSubLevel subLevel = null;
        for (var entry : units.entrySet()) {
            BlockPos pos = entry.getValue().unit.getBlockPos();
            List<Start> starts = new ArrayList<>();
            for (Direction direction : Direction.values()) {
                starts.add(new Start(pos.relative(direction), direction.getOpposite()));
            }
            seeds.add(new Seed(pos, starts, entry.getKey()));
            subLevel = entry.getValue().subLevel;
        }
        return subLevel == null ? new ShipAtmosphere(List.of()) : scanRooms(subLevel, seeds, previous);
    }

    static ShipAtmosphere scanWorldRooms(Level level,
                                         Map<Long, AtmosphericControlUnitBlockEntity> units,
                                         ShipAtmosphere previous) {
        List<Seed> seeds = new ArrayList<>();
        for (var entry : units.entrySet()) {
            BlockPos pos = entry.getValue().getBlockPos();
            List<Start> starts = new ArrayList<>();
            for (Direction direction : Direction.values()) {
                starts.add(new Start(pos.relative(direction), direction.getOpposite()));
            }
            seeds.add(new Seed(pos, starts, entry.getKey()));
        }
        boolean ambientOxygen = !SpaceConstants.isSpace(level)
                && SpaceCatalog.environmentForDimension(level.dimension()).oxygen();
        ShipAtmosphere atmosphere = scanRooms(level, seeds, previous, null, !ambientOxygen, true);
        if (ambientOxygen) {
            LongOpenHashSet ambientExteriorCells = new LongOpenHashSet();
            if (previous != null) {
                for (Compartment oldRoom : previous.rooms()) {
                    if (oldRoom.ambientExterior) ambientExteriorCells.addAll(oldRoom.cells);
                }
            }
            for (Compartment room : atmosphere.rooms()) {
                boolean trappedAmbientAir = previous == null
                        || room.cells.longStream().anyMatch(ambientExteriorCells::contains);
                if (room.sealed && trappedAmbientAir) room.setOxygenMoles(room.targetOxygenMoles());
            }
        }
        return atmosphere;
    }

    static ShipAtmosphere scanFromPorts(ServerSubLevel subLevel, Set<Long> ports, ShipAtmosphere previous) {
        Level level = subLevel.getLevel();
        List<Seed> seeds = new ArrayList<>();
        for (long port : ports) {
            BlockPos pos = BlockPos.of(port);
            Direction front = front(level.getBlockState(pos));
            if (front == null) continue;
            List<BlockPos> candidates = new ArrayList<>();
            BlockPos backing = pos.relative(front.getOpposite());
            for (Direction direction : Direction.values()) {
                if (direction == front) continue;
                candidates.add(pos.relative(direction));
                if (direction != front.getOpposite()) candidates.add(backing.relative(direction));
            }
            candidates.add(backing.relative(front.getOpposite()));
            List<Start> starts = new ArrayList<>();
            for (BlockPos candidate : candidates) {
                if (hasAir(level, candidate) && opensIntoSealedRoom(subLevel, candidate)) {
                    starts.add(new Start(candidate, null));
                }
            }
            seeds.add(new Seed(pos, starts, null));
        }
        return scanRooms(subLevel, seeds, previous);
    }

    private static boolean opensIntoSealedRoom(ServerSubLevel subLevel, BlockPos start) {
        Level level = subLevel.getLevel();
        var bounds = subLevel.getPlot().getBoundingBox();
        Map<BlockPos, AirTopology> topologies = new java.util.HashMap<>();
        ArrayDeque<AirNode> queue = new ArrayDeque<>();
        Set<AirNode> visited = new HashSet<>();
        AirTopology first = topology(level, start, topologies);
        for (int component = 0; component < first.componentCount; component++) {
            queue.add(new AirNode(start, component));
        }
        while (!queue.isEmpty()) {
            AirNode node = queue.removeFirst();
            if (!visited.add(node)) continue;
            if (visited.size() > MAX_SCAN_CELLS_PER_SHIP) return false;
            AirTopology current = topology(level, node.pos, topologies);
            for (Direction direction : Direction.values()) {
                if (!current.touches(node.component, direction)) continue;
                BlockPos next = node.pos.relative(direction);
                if (outside(bounds, next)) return false;
                if (next.getY() < level.getMinBuildHeight() || next.getY() >= level.getMaxBuildHeight()) return false;
                if (!level.hasChunkAt(next)) return false;
                AirTopology neighbor = topology(level, next, topologies);
                current.forEachConnectedComponent(node.component, direction, neighbor,
                        component -> queue.add(new AirNode(next, component)));
            }
        }
        return !visited.isEmpty();
    }

    private static ShipAtmosphere scanRooms(ServerSubLevel subLevel, List<Seed> seeds, ShipAtmosphere previous) {
        ShipAtmosphere atmosphere = scanRooms(subLevel.getLevel(), seeds, previous,
                subLevel.getPlot().getBoundingBox(), true, false);
        for (Compartment room : atmosphere.rooms()) {
            room.ship = subLevel;
            room.vacuumOutside = true;
        }
        return atmosphere;
    }

    private static ShipAtmosphere scanRooms(Level level, List<Seed> seeds,
                                             ShipAtmosphere previous, BoundingBox3ic bounds,
                                             boolean vacuumOutside, boolean surfaceBoundary) {
        List<Compartment> rooms = new ArrayList<>();
        int remainingCells = MAX_SCAN_CELLS_PER_SHIP;
        for (Seed seed : seeds) {
            Compartment adjacent = adjacentRoom(rooms, seed);
            if (adjacent != null) {
                seed.addTo(adjacent);
                continue;
            }

            Compartment scanned = scan(level, bounds, seed, remainingCells, vacuumOutside, surfaceBoundary);
            remainingCells -= scanned.cells.size();
            seed.addTo(scanned);
            var iterator = rooms.iterator();
            while (iterator.hasNext()) {
                Compartment room = iterator.next();
                if (!room.sharesAirComponent(scanned)) continue;
                scanned.merge(room);
                iterator.remove();
            }
            rooms.add(scanned);
        }

        for (Compartment room : rooms) room.scannedComponents = null;

        for (Compartment room : rooms) {
            if (room.reachesExterior && room.vacuumOutside && room.vents.isEmpty()) {
                room.vents.addAll(findVents(level, bounds, room.cells, room.cells));
            }
        }

        if (previous != null) {
            Map<Compartment, Double> totalOverlapByOldRoom = new java.util.IdentityHashMap<>();
            for (Compartment oldRoom : previous.rooms) {
                double overlap = 0;
                for (Compartment room : rooms) overlap += room.overlapVolume(oldRoom);
                totalOverlapByOldRoom.put(oldRoom, overlap);
            }
            for (Compartment room : rooms) {
                LongOpenHashSet previousCells = new LongOpenHashSet();
                LongSet reachableCells = room.reachesExterior ? new LongOpenHashSet(room.cells) : LongOpenHashSet.of();
                boolean wasUnsealed = !room.sealed;
                room.setOxygenMoles(0.0);
                if (wasUnsealed) room.freeVolumeM3 = 0.0;
                for (Compartment oldRoom : previous.rooms) {
                    double overlap = room.overlapVolume(oldRoom);
                    double totalOverlap = totalOverlapByOldRoom.get(oldRoom);
                    if (overlap == 0 || totalOverlap == 0) continue;
                    double share = overlap / totalOverlap;
                    room.setOxygenMoles(room.oxygenMoles + oldRoom.oxygenMoles * share);
                    if (wasUnsealed) {
                        room.freeVolumeM3 += oldRoom.freeVolumeM3 * share;
                        previousCells.addAll(oldRoom.cells);
                    }
                }
                if (wasUnsealed && !previousCells.isEmpty()) {
                    room.cells.retainAll(previousCells);
                    if (room.reachesExterior && room.vacuumOutside) {
                        room.vents.addAll(findVents(level, bounds, room.cells, reachableCells));
                    }
                }
            }
            if (bounds == null) {
                for (Compartment oldRoom : previous.rooms) {
                    if (totalOverlapByOldRoom.get(oldRoom) == 0.0 && oldRoom.oxygenMoles > 0.0
                            && oldRoom.cells.longStream().anyMatch(pos -> !level.hasChunkAt(BlockPos.of(pos)))) {
                        Compartment unloaded = new Compartment(oldRoom.cellVolumes, false, false);
                        unloaded.freeVolumeM3 = oldRoom.freeVolumeM3;
                        unloaded.setOxygenMoles(oldRoom.oxygenMoles);
                        rooms.add(unloaded);
                    }
                }
            }
        }
        return new ShipAtmosphere(rooms);
    }

    private static List<Vent> findVents(Level level, BoundingBox3ic bounds, LongSet previousCells,
                                        LongSet reachableCells) {
        Map<BlockPos, AirTopology> topologies = new java.util.HashMap<>();
        List<Vent> vents = new ArrayList<>();
        for (LongIterator iterator = previousCells.iterator(); iterator.hasNext();) {
            BlockPos pos = BlockPos.of(iterator.nextLong());
            AirTopology inside = topology(level, pos, topologies);
            for (Direction direction : Direction.values()) {
                BlockPos next = pos.relative(direction);
                if (previousCells.contains(next.asLong())) continue;
                boolean exitsShip = bounds != null && outside(bounds, next);
                if (exitsShip) {
                    double area = inside.faceArea(direction);
                    if (area > 0.0) vents.add(new Vent(pos, direction, area));
                    continue;
                }
                if (!reachableCells.contains(next.asLong())) continue;
                if (!level.hasChunkAt(next)) continue;
                AirTopology outside = topology(level, next, topologies);
                double area = inside.connectedArea(direction, outside);
                if (area > 0.0) vents.add(new Vent(pos, direction, area));
            }
        }
        return vents;
    }

    private static Compartment adjacentRoom(List<Compartment> rooms, Seed seed) {
        for (Start start : seed.starts) {
            for (Compartment room : rooms) {
                if (room.cells.contains(start.pos.asLong())) return room;
            }
        }
        return null;
    }

    private static Compartment scan(Level level, BoundingBox3ic bounds, Seed seed, int remainingCells,
                                    boolean vacuumOutside, boolean surfaceBoundary) {
        Map<BlockPos, AirTopology> topologies = new java.util.HashMap<>();
        ArrayDeque<AirNode> queue = new ArrayDeque<>();
        Set<AirNode> visited = new HashSet<>();
        LongOpenHashSet cells = new LongOpenHashSet();
        Set<BlockPos> connectors = new HashSet<>();
        Set<BlockPos> walls = new HashSet<>();
        Set<Long> mounted = new HashSet<>();
        boolean sealed = true;
        boolean reachesExterior = false;
        boolean ambientExterior = false;
        Long2DoubleOpenHashMap cellVolumes = new Long2DoubleOpenHashMap();
        Map<AirNode, Double> scannedComponents = new java.util.HashMap<>();
        for (Start start : seed.starts) {
            if (bounds != null && outside(bounds, start.pos)
                    || start.pos.getY() < level.getMinBuildHeight() || start.pos.getY() >= level.getMaxBuildHeight()
                    || !level.hasChunkAt(start.pos)) {
                continue;
            }
            AirTopology topology = topology(level, start.pos, topologies);
            for (int component = 0; component < topology.componentCount; component++) {
                if (start.entryFace == null || topology.touches(component, start.entryFace)) {
                    queue.add(new AirNode(start.pos, component));
                }
            }
        }
        while (!queue.isEmpty()) {
            AirNode node = queue.removeFirst();
            BlockPos pos = node.pos;
            if (bounds != null && outside(bounds, pos)) {
                sealed = false;
                reachesExterior = true;
                continue;
            }
            if (pos.getY() < level.getMinBuildHeight() || pos.getY() >= level.getMaxBuildHeight()) {
                sealed = false;
                continue;
            }
            if (!visited.add(node)) continue;
            if (!level.hasChunkAt(pos)) {
                sealed = false;
                break;
            }
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof DockingConnectorBlock) {
                connectors.add(pos);
                continue;
            }
            if (!state.getCollisionShape(level, pos, CollisionContext.empty()).isEmpty() && walls.add(pos)) {
                collectMountedConnectors(level, pos, mounted);
            }
            AirTopology current = topology(level, pos, topologies);
            if (current.componentCount == 0) {
                continue;
            }
            long packedPos = pos.asLong();
            if (!cells.contains(packedPos) && remainingCells <= 0) {
                sealed = false;
                break;
            }
            if (cells.add(packedPos)) remainingCells--;
            double volume = current.volume(node.component);
            scannedComponents.put(node, volume);
            cellVolumes.addTo(packedPos, volume);
            if (surfaceBoundary && pos.getY() >= level.getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ())) {
                sealed = false;
                reachesExterior = true;
                ambientExterior |= !vacuumOutside;
                continue;
            }
            for (Direction direction : Direction.values()) {
                if (!current.touches(node.component, direction)) continue;
                BlockPos next = pos.relative(direction);
                if (bounds != null && outside(bounds, next)) {
                    sealed = false;
                    reachesExterior = true;
                    continue;
                }
                if (next.getY() < level.getMinBuildHeight() || next.getY() >= level.getMaxBuildHeight()
                        || !level.hasChunkAt(next)) {
                    sealed = false;
                    continue;
                }
                AirTopology neighbor = topology(level, next, topologies);
                current.forEachConnectedComponent(node.component, direction, neighbor,
                        component -> queue.add(new AirNode(next, component)));
            }
        }

        Compartment room = new Compartment(cellVolumes, sealed, reachesExterior);
        room.vacuumOutside = bounds != null || vacuumOutside;
        room.ambientExterior = ambientExterior;
        room.scannedComponents = scannedComponents;
        room.ports.addAll(mounted);
        for (BlockPos connector : connectors) {
            if (facesOutOf(room, connector, front(level.getBlockState(connector)))) {
                room.ports.add(connector.asLong());
            }
        }
        return room;
    }

    private static void collectMountedConnectors(Level level, BlockPos wall, Set<Long> mounted) {
        for (Direction direction : Direction.values()) {
            BlockPos next = wall.relative(direction);
            BlockState state = level.getBlockState(next);
            if (state.getBlock() instanceof DockingConnectorBlock && front(state) == direction) {
                mounted.add(next.asLong());
            }
        }
    }

    private static boolean hasAir(Level level, BlockPos pos) {
        return topology(level, pos, new java.util.HashMap<>()).componentCount > 0;
    }

    private static AirTopology topology(Level level, BlockPos pos, Map<BlockPos, AirTopology> cache) {
        return cache.computeIfAbsent(pos.immutable(), ignored -> AirTopology.create(
                level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.empty())));
    }

    private static boolean facesOutOf(Compartment room, BlockPos connector, Direction front) {
        if (front == null || room.cells.contains(connector.relative(front).asLong())) return false;
        for (Direction direction : Direction.values()) {
            if (direction != front && room.cells.contains(connector.relative(direction).asLong())) return true;
        }
        return false;
    }

    private static Direction front(BlockState state) {
        return state.hasProperty(BlockStateProperties.FACING) ? state.getValue(BlockStateProperties.FACING) : null;
    }

    private static boolean outside(BoundingBox3ic bounds, BlockPos pos) {
        return pos.getX() < bounds.minX() || pos.getX() > bounds.maxX()
                || pos.getY() < bounds.minY() || pos.getY() > bounds.maxY()
                || pos.getZ() < bounds.minZ() || pos.getZ() > bounds.maxZ();
    }

    private record Seed(BlockPos pos, List<Start> starts, Long distributor) {
        void addTo(Compartment room) {
            if (distributor != null) room.distributors.add(distributor);
            else room.ports.add(pos.asLong());
        }
    }

    private record Start(BlockPos pos, Direction entryFace) {}
    private record AirNode(BlockPos pos, int component) {}

    private record FacePatch(int component, double minU, double maxU, double minV, double maxV) {
        boolean overlaps(FacePatch other) {
            return Math.min(maxU, other.maxU) > Math.max(minU, other.minU)
                    && Math.min(maxV, other.maxV) > Math.max(minV, other.minV);
        }

        double overlapArea(FacePatch other) {
            return Math.max(0.0, Math.min(maxU, other.maxU) - Math.max(minU, other.minU))
                    * Math.max(0.0, Math.min(maxV, other.maxV) - Math.max(minV, other.minV));
        }

        double area() { return (maxU - minU) * (maxV - minV); }
    }

    private static final class AirTopology {
        private static final AirTopology EMPTY = empty();
        private final int componentCount;
        private final EnumMap<Direction, List<FacePatch>[]> faces;
        private final double[] componentVolumes;

        private AirTopology(int componentCount, EnumMap<Direction, List<FacePatch>[]> faces,
                            double[] componentVolumes) {
            this.componentCount = componentCount;
            this.faces = faces;
            this.componentVolumes = componentVolumes;
        }

        double volume(int component) { return componentVolumes[component]; }

        double faceArea(Direction direction) {
            double area = 0.0;
            for (List<FacePatch> patches : faces.get(direction)) {
                for (FacePatch patch : patches) area += patch.area();
            }
            return area;
        }

        double connectedArea(Direction direction, AirTopology other) {
            double area = 0.0;
            for (List<FacePatch> insidePatches : faces.get(direction)) {
                for (FacePatch inside : insidePatches) {
                    for (List<FacePatch> outsidePatches : other.faces.get(direction.getOpposite())) {
                        for (FacePatch outside : outsidePatches) area += inside.overlapArea(outside);
                    }
                }
            }
            return area;
        }

        static AirTopology create(VoxelShape shape) {
            List<AABB> boxes = shape.toAabbs();
            if (boxes.isEmpty()) return EMPTY_AIR;
            if (boxes.size() == 1) {
                AABB box = boxes.getFirst();
                if (box.minX <= 0 && box.minY <= 0 && box.minZ <= 0
                        && box.maxX >= 1 && box.maxY >= 1 && box.maxZ >= 1) return EMPTY;
            }

            double[] xs = coordinates(boxes, 0);
            double[] ys = coordinates(boxes, 1);
            double[] zs = coordinates(boxes, 2);
            int nx = xs.length - 1, ny = ys.length - 1, nz = zs.length - 1;
            int[] components = new int[nx * ny * nz];
            Arrays.fill(components, -1);
            for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++) {
                double cx = (xs[x] + xs[x + 1]) * 0.5;
                double cy = (ys[y] + ys[y + 1]) * 0.5;
                double cz = (zs[z] + zs[z + 1]) * 0.5;
                for (AABB box : boxes) {
                    if (cx >= box.minX && cx < box.maxX && cy >= box.minY && cy < box.maxY
                            && cz >= box.minZ && cz < box.maxZ) {
                        components[index(x, y, z, ny, nz)] = -2;
                        break;
                    }
                }
            }

            int count = 0;
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (int i = 0; i < components.length; i++) {
                if (components[i] != -1) continue;
                components[i] = count;
                queue.add(i);
                while (!queue.isEmpty()) {
                    int cell = queue.removeFirst();
                    int z = cell % nz, y = cell / nz % ny, x = cell / (ny * nz);
                    for (int axis = 0; axis < 3; axis++) for (int step = -1; step <= 1; step += 2) {
                        int xx = x, yy = y, zz = z;
                        if (axis == 0) xx += step;
                        else if (axis == 1) yy += step;
                        else zz += step;
                        if (xx < 0 || xx >= nx || yy < 0 || yy >= ny || zz < 0 || zz >= nz) continue;
                        int neighbor = index(xx, yy, zz, ny, nz);
                        if (components[neighbor] == -1) {
                            components[neighbor] = count;
                            queue.add(neighbor);
                        }
                    }
                }
                count++;
            }

            double[] componentVolumes = new double[count];
            for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++) {
                int component = components[index(x, y, z, ny, nz)];
                if (component >= 0) {
                    componentVolumes[component] += (xs[x + 1] - xs[x]) * (ys[y + 1] - ys[y])
                            * (zs[z + 1] - zs[z]);
                }
            }

            EnumMap<Direction, List<FacePatch>[]> faces = new EnumMap<>(Direction.class);
            for (Direction direction : Direction.values()) {
                @SuppressWarnings("unchecked") List<FacePatch>[] patches = new List[count];
                Arrays.setAll(patches, ignored -> new ArrayList<>());
                faces.put(direction, patches);
            }
            for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++) {
                int component = components[index(x, y, z, ny, nz)];
                if (component < 0) continue;
                if (x == 0) add(faces, Direction.WEST, component, ys[y], ys[y + 1], zs[z], zs[z + 1]);
                if (x == nx - 1) add(faces, Direction.EAST, component, ys[y], ys[y + 1], zs[z], zs[z + 1]);
                if (y == 0) add(faces, Direction.DOWN, component, xs[x], xs[x + 1], zs[z], zs[z + 1]);
                if (y == ny - 1) add(faces, Direction.UP, component, xs[x], xs[x + 1], zs[z], zs[z + 1]);
                if (z == 0) add(faces, Direction.NORTH, component, xs[x], xs[x + 1], ys[y], ys[y + 1]);
                if (z == nz - 1) add(faces, Direction.SOUTH, component, xs[x], xs[x + 1], ys[y], ys[y + 1]);
            }
            return new AirTopology(count, faces, componentVolumes);
        }

        boolean touches(int component, Direction direction) {
            return !faces.get(direction)[component].isEmpty();
        }

        void forEachConnectedComponent(int component, Direction direction, AirTopology other,
                                       java.util.function.IntConsumer consumer) {
            for (FacePatch patch : faces.get(direction)[component]) {
                for (List<FacePatch> adjacentPatches : other.faces.get(direction.getOpposite())) {
                    for (FacePatch adjacent : adjacentPatches) {
                        if (patch.overlaps(adjacent)) consumer.accept(adjacent.component);
                    }
                }
            }
        }

        private static AirTopology fullAir() {
            EnumMap<Direction, List<FacePatch>[]> faces = new EnumMap<>(Direction.class);
            for (Direction direction : Direction.values()) {
                @SuppressWarnings("unchecked") List<FacePatch>[] patches = new List[]{new ArrayList<>()};
                patches[0].add(new FacePatch(0, 0, 1, 0, 1));
                faces.put(direction, patches);
            }
            return new AirTopology(1, faces, new double[]{1.0});
        }

        private static AirTopology empty() {
            EnumMap<Direction, List<FacePatch>[]> faces = new EnumMap<>(Direction.class);
            for (Direction direction : Direction.values()) {
                @SuppressWarnings("unchecked") List<FacePatch>[] patches = new List[0];
                faces.put(direction, patches);
            }
            return new AirTopology(0, faces, new double[0]);
        }

        private static void add(EnumMap<Direction, List<FacePatch>[]> faces, Direction direction, int component,
                                double minU, double maxU, double minV, double maxV) {
            faces.get(direction)[component].add(new FacePatch(component, minU, maxU, minV, maxV));
        }

        private static double[] coordinates(List<AABB> boxes, int axis) {
            TreeSet<Double> values = new TreeSet<>();
            values.add(0.0);
            values.add(1.0);
            for (AABB box : boxes) {
                double min = axis == 0 ? box.minX : axis == 1 ? box.minY : box.minZ;
                double max = axis == 0 ? box.maxX : axis == 1 ? box.maxY : box.maxZ;
                values.add(Math.clamp(min, 0.0, 1.0));
                values.add(Math.clamp(max, 0.0, 1.0));
            }
            return values.stream().mapToDouble(Double::doubleValue).toArray();
        }

        private static int index(int x, int y, int z, int ny, int nz) {
            return (x * ny + y) * nz + z;
        }
    }

    record UnitRef(AtmosphericControlUnitBlockEntity unit, ServerSubLevel subLevel) {}

    record Vent(BlockPos position, Direction direction, double area) {}

    static final class ShipAtmosphere {
        private final List<Compartment> rooms;
        private final Map<Long, List<Compartment>> roomsByChunk;
        private long oxygenRevision;

        ShipAtmosphere(List<Compartment> rooms) {
            this.rooms = rooms;
            for (Compartment room : rooms) room.atmosphere = this;
            if (rooms.size() < ROOM_INDEX_THRESHOLD) {
                roomsByChunk = Map.of();
                return;
            }

            Map<Long, List<Compartment>> index = new java.util.HashMap<>();
            for (Compartment room : rooms) {
                Set<Long> chunks = new HashSet<>();
                for (LongIterator iterator = room.cells.iterator(); iterator.hasNext();) {
                    BlockPos cell = BlockPos.of(iterator.nextLong());
                    chunks.add(ChunkPos.asLong(cell.getX() >> 4, cell.getZ() >> 4));
                }
                for (long chunk : chunks) {
                    index.computeIfAbsent(chunk, ignored -> new ArrayList<>()).add(room);
                }
            }
            roomsByChunk = index;
        }

        List<Compartment> rooms() {
            return rooms;
        }

        long oxygenRevision() {
            return oxygenRevision;
        }

        Compartment roomAt(BlockPos pos) {
            if (!roomsByChunk.isEmpty()) {
                List<Compartment> candidates = roomsByChunk.get(
                        ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
                if (candidates == null) return null;
                for (Compartment room : candidates) {
                    if (room.cells.contains(pos.asLong())) return room;
                }
                return null;
            }
            for (Compartment room : rooms) {
                if (room.cells.contains(pos.asLong())) return room;
            }
            return null;
        }

        Compartment roomWithPort(long port) {
            for (Compartment room : rooms) {
                if (room.ports.contains(port)) return room;
            }
            return null;
        }
    }

    static final class Compartment {
        static final double BREATHABLE_OXYGEN_PRESSURE_PA = 16_000.0;
        final LongSet cells;
        final Long2DoubleOpenHashMap cellVolumes;
        final Set<Long> distributors = new HashSet<>();
        final Set<Long> ports = new HashSet<>();
        final List<Vent> vents = new ArrayList<>();
        ShipAtmosphere atmosphere;
        ServerSubLevel ship;
        Map<AirNode, Double> scannedComponents;
        boolean sealed;
        boolean reachesExterior;
        boolean vacuumOutside;
        boolean ambientExterior;
        double freeVolumeM3;
        double oxygenMoles;

        Compartment(Long2DoubleOpenHashMap cellVolumes, boolean sealed, boolean reachesExterior) {
            this.cellVolumes = cellVolumes;
            this.cells = cellVolumes.keySet();
            this.sealed = sealed;
            for (double volume : cellVolumes.values()) this.freeVolumeM3 += volume;
            this.reachesExterior = reachesExterior;
        }

        double oxygenPartialPressurePa() {
            return freeVolumeM3 <= 0.0 ? 0.0
                    : oxygenMoles * OxygenStorage.GAS_CONSTANT * OxygenStorage.ROOM_TEMPERATURE_K
                    / freeVolumeM3;
        }

        double targetOxygenMoles() {
            return freeVolumeM3 * OxygenStorage.TARGET_OXYGEN_PRESSURE_PA
                    / (OxygenStorage.GAS_CONSTANT * OxygenStorage.ROOM_TEMPERATURE_K);
        }

        void setOxygenMoles(double value) {
            if (Double.doubleToLongBits(oxygenMoles) == Double.doubleToLongBits(value)) return;
            oxygenMoles = value;
            if (atmosphere != null) atmosphere.oxygenRevision++;
        }

        boolean sharesAirComponent(Compartment other) {
            return other.scannedComponents.keySet().stream().anyMatch(scannedComponents::containsKey);
        }

        double overlapVolume(Compartment oldRoom) {
            double volume = 0.0;
            for (Long2DoubleMap.Entry cell : cellVolumes.long2DoubleEntrySet()) {
                volume += Math.min(cell.getDoubleValue(), oldRoom.cellVolumes.get(cell.getLongKey()));
            }
            return volume;
        }

        void merge(Compartment other) {
            other.scannedComponents.forEach((node, volume) -> {
                if (scannedComponents.putIfAbsent(node, volume) == null) {
                    cellVolumes.addTo(node.pos().asLong(), volume);
                    freeVolumeM3 += volume;
                }
            });
            setOxygenMoles(oxygenMoles + other.oxygenMoles);
            distributors.addAll(other.distributors);
            ports.addAll(other.ports);
            vents.addAll(other.vents);
            sealed &= other.sealed;
            reachesExterior |= other.reachesExterior;
            vacuumOutside |= other.vacuumOutside;
            ambientExterior |= other.ambientExterior;
        }
    }
}
