package com.encdata.astronautics.content.misc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

final class RoomAtmosphereData extends SavedData {
    private static final Factory<RoomAtmosphereData> FACTORY =
            new Factory<>(RoomAtmosphereData::new, RoomAtmosphereData::load);
    private final Map<String, ShipAtmosphereScanner.ShipAtmosphere> atmospheres = new HashMap<>();

    static RoomAtmosphereData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "astronautics_room_air");
    }

    ShipAtmosphereScanner.ShipAtmosphere get(String key) {
        return atmospheres.get(key);
    }

    void track(String key, ShipAtmosphereScanner.ShipAtmosphere atmosphere) {
        if (atmosphere.rooms().isEmpty()) atmospheres.remove(key);
        else atmospheres.put(key, atmosphere);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        atmospheres.forEach((key, atmosphere) -> {
            ListTag rooms = new ListTag();
            for (var room : atmosphere.rooms()) {
                if (room.oxygenMoles <= 0.0 || room.cells.isEmpty()) continue;
                CompoundTag encoded = new CompoundTag();
                encoded.putDouble("oxygen", room.oxygenMoles);
                encoded.putDouble("volume", room.freeVolumeM3);
                long[] cells = new long[room.cellVolumes.size() * 2];
                int index = 0;
                for (var cell : room.cellVolumes.entrySet()) {
                    cells[index++] = cell.getKey().asLong();
                    cells[index++] = Double.doubleToLongBits(cell.getValue());
                }
                encoded.putLongArray("cells", cells);
                rooms.add(encoded);
            }
            if (!rooms.isEmpty()) tag.put(key, rooms);
        });
        return tag;
    }

    private static RoomAtmosphereData load(CompoundTag tag, HolderLookup.Provider registries) {
        RoomAtmosphereData data = new RoomAtmosphereData();
        for (String key : tag.getAllKeys()) {
            var rooms = new ArrayList<ShipAtmosphereScanner.Compartment>();
            ListTag encodedRooms = tag.getList(key, CompoundTag.TAG_COMPOUND);
            for (int i = 0; i < encodedRooms.size(); i++) {
                CompoundTag encoded = encodedRooms.getCompound(i);
                Map<BlockPos, Double> volumes = new HashMap<>();
                long[] cells = encoded.getLongArray("cells");
                for (int cell = 0; cell + 1 < cells.length; cell += 2) {
                    volumes.put(BlockPos.of(cells[cell]), Double.longBitsToDouble(cells[cell + 1]));
                }
                var room = new ShipAtmosphereScanner.Compartment(volumes, false, false);
                room.freeVolumeM3 = encoded.getDouble("volume");
                room.oxygenMoles = encoded.getDouble("oxygen");
                rooms.add(room);
            }
            data.atmospheres.put(key, new ShipAtmosphereScanner.ShipAtmosphere(rooms));
        }
        return data;
    }
}
