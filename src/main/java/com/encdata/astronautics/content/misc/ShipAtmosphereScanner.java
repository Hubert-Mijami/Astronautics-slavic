package com.encdata.astronautics.content.misc;

import com.encdata.astronautics.content.blocks.atmospheric_control.AtmosphericControlUnitBlockEntity;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.simulated_team.simulated.content.blocks.docking_connector.DockingConnectorBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
    private static final double OXYGEN_PER_CELL = 100.0;
    private static final int MAX_SCAN_CELLS_PER_SHIP = 131_072;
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
        return scanRooms(level, seeds, previous, null);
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
        return scanRooms(subLevel.getLevel(), seeds, previous, subLevel.getPlot().getBoundingBox());
    }

    private static ShipAtmosphere scanRooms(Level level, List<Seed> seeds,
                                             ShipAtmosphere previous, BoundingBox3ic bounds) {
        List<Compartment> rooms = new ArrayList<>();
        int remainingCells = MAX_SCAN_CELLS_PER_SHIP;
        for (Seed seed : seeds) {
            Compartment adjacent = adjacentRoom(rooms, seed);
            if (adjacent != null) {
                seed.addTo(adjacent);
                continue;
            }

            Compartment scanned = scan(level, bounds, seed, remainingCells);
            remainingCells -= scanned.cells.size();
            seed.addTo(scanned);
            Compartment match = null;
            for (Compartment room : rooms) {
                if (room.overlapSize(scanned) > 0) {
                    match = room;
                    break;
                }
            }
            if (match == null) rooms.add(scanned);
            else match.merge(scanned);
        }

        if (previous != null) {
            Set<Compartment> retained = new HashSet<>();
            for (Compartment room : rooms) {
                Compartment best = null;
                int largestOverlap = 0;
                for (Compartment oldRoom : previous.rooms) {
                    if (retained.contains(oldRoom)) continue;
                    int overlap = room.overlapSize(oldRoom);
                    if (overlap > largestOverlap) {
                        largestOverlap = overlap;
                        best = oldRoom;
                    }
                }
                if (best != null) {
                    room.oxygen = Math.min(room.capacity(), best.oxygen);
                    retained.add(best);
                }
            }
        }
        return new ShipAtmosphere(rooms);
    }

    private static Compartment adjacentRoom(List<Compartment> rooms, Seed seed) {
        for (Start start : seed.starts) {
            for (Compartment room : rooms) {
                if (room.cells.contains(start.pos)) return room;
            }
        }
        return null;
    }

    private static Compartment scan(Level level, BoundingBox3ic bounds, Seed seed, int remainingCells) {
        Map<BlockPos, AirTopology> topologies = new java.util.HashMap<>();
        ArrayDeque<AirNode> queue = new ArrayDeque<>();
        Set<AirNode> visited = new HashSet<>();
        Set<BlockPos> cells = new HashSet<>();
        Set<BlockPos> connectors = new HashSet<>();
        Set<BlockPos> walls = new HashSet<>();
        Set<Long> mounted = new HashSet<>();
        boolean sealed = true;
        for (Start start : seed.starts) {
            if (bounds != null && outside(bounds, start.pos)
                    || start.pos.getY() < level.getMinBuildHeight() || start.pos.getY() >= level.getMaxBuildHeight()
                    || !level.hasChunkAt(start.pos)) {
                sealed = false;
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
            if (!cells.contains(pos) && remainingCells <= 0) {
                sealed = false;
                break;
            }
            if (cells.add(pos)) remainingCells--;
            for (Direction direction : Direction.values()) {
                if (!current.touches(node.component, direction)) continue;
                BlockPos next = pos.relative(direction);
                if (bounds != null && outside(bounds, next)
                        || next.getY() < level.getMinBuildHeight() || next.getY() >= level.getMaxBuildHeight()
                        || !level.hasChunkAt(next)) {
                    sealed = false;
                    continue;
                }
                AirTopology neighbor = topology(level, next, topologies);
                current.forEachConnectedComponent(node.component, direction, neighbor,
                        component -> queue.add(new AirNode(next, component)));
            }
        }

        Compartment room = new Compartment(cells, sealed);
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
        if (front == null || room.cells.contains(connector.relative(front))) return false;
        for (Direction direction : Direction.values()) {
            if (direction != front && room.cells.contains(connector.relative(direction))) return true;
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
    }

    private static final class AirTopology {
        private static final AirTopology EMPTY = empty();
        private final int componentCount;
        private final EnumMap<Direction, List<FacePatch>[]> faces;

        private AirTopology(int componentCount, EnumMap<Direction, List<FacePatch>[]> faces) {
            this.componentCount = componentCount;
            this.faces = faces;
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
            return new AirTopology(count, faces);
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
            return new AirTopology(1, faces);
        }

        private static AirTopology empty() {
            EnumMap<Direction, List<FacePatch>[]> faces = new EnumMap<>(Direction.class);
            for (Direction direction : Direction.values()) {
                @SuppressWarnings("unchecked") List<FacePatch>[] patches = new List[0];
                faces.put(direction, patches);
            }
            return new AirTopology(0, faces);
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

    record ShipAtmosphere(List<Compartment> rooms) {
        Compartment roomAt(BlockPos pos) {
            for (Compartment room : rooms) {
                if (room.cells.contains(pos)) return room;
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
        final Set<BlockPos> cells;
        final Set<Long> distributors = new HashSet<>();
        final Set<Long> ports = new HashSet<>();
        boolean sealed;
        double oxygen;

        Compartment(Set<BlockPos> cells, boolean sealed) {
            this.cells = cells;
            this.sealed = sealed;
        }

        double capacity() {
            return cells.size() * OXYGEN_PER_CELL;
        }

        int overlapSize(Compartment other) {
            Set<BlockPos> smaller = cells.size() <= other.cells.size() ? cells : other.cells;
            Set<BlockPos> larger = smaller == cells ? other.cells : cells;
            int count = 0;
            for (BlockPos pos : smaller) {
                if (larger.contains(pos)) count++;
            }
            return count;
        }

        void merge(Compartment other) {
            cells.addAll(other.cells);
            distributors.addAll(other.distributors);
            ports.addAll(other.ports);
            sealed &= other.sealed;
        }
    }
}
