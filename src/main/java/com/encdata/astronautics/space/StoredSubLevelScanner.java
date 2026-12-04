package com.encdata.astronautics.space;

import dev.ryanhcode.sable.sublevel.storage.holding.SavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunk;
import dev.ryanhcode.sable.sublevel.storage.region.SubLevelRegionFile;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelStorage;
import net.minecraft.world.level.ChunkPos;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

final class StoredSubLevelScanner {
    private StoredSubLevelScanner() {}

    static Map<Long, List<StoredSubLevel>> scan(SubLevelStorage storage,
                                                BooleanSupplier current,
                                                int spatialCellBlocks) throws IOException {
        Path folder = storage.getFolder();
        if (!Files.isDirectory(folder)) return Map.of();

        Map<Long, List<StoredSubLevel>> result = new HashMap<>();
        try (DirectoryStream<Path> regionFiles = Files.newDirectoryStream(folder,
                path -> path.getFileName().toString().endsWith(SubLevelRegionFile.FILE_EXTENSION))) {
            for (Path regionFile : regionFiles) {
                if (!current.getAsBoolean()) return Map.of();
                String name = regionFile.getFileName().toString();
                String region = name.substring(0, name.length() - SubLevelRegionFile.FILE_EXTENSION.length());
                String[] parts = region.split("\\.");
                if (parts.length != 3) continue;

                int regionX;
                int regionZ;
                try {
                    regionX = Integer.parseInt(parts[1]);
                    regionZ = Integer.parseInt(parts[2]);
                } catch (NumberFormatException ignored) {
                    continue;
                }

                for (int localX = 0; localX < SubLevelRegionFile.SIDE_LENGTH; localX++) {
                    for (int localZ = 0; localZ < SubLevelRegionFile.SIDE_LENGTH; localZ++) {
                        if (!current.getAsBoolean()) return Map.of();
                        ChunkPos chunkPos = new ChunkPos(
                                regionX * SubLevelRegionFile.SIDE_LENGTH + localX,
                                regionZ * SubLevelRegionFile.SIDE_LENGTH + localZ);
                        SubLevelHoldingChunk chunk = storage.attemptLoadHoldingChunk(chunkPos);
                        if (chunk == null) continue;

                        for (SavedSubLevelPointer pointer : chunk.getSubLevelPointers()) {
                            SubLevelData data = storage.attemptLoadSubLevel(chunkPos, pointer);
                            if (data == null) continue;
                            var position = data.pose().position();
                            StoredSubLevel stored = new StoredSubLevel(data.uuid(), chunkPos.x, chunkPos.z,
                                    pointer.storageIndex(), pointer.subLevelIndex(),
                                    position.x, position.y, position.z);
                            long cell = ChunkPos.asLong(
                                    (int) Math.floor(position.x / spatialCellBlocks),
                                    (int) Math.floor(position.z / spatialCellBlocks));
                            result.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(stored);
                        }
                    }
                }
            }
        }
        return result;
    }

    record StoredSubLevel(UUID id, int pointerChunkX, int pointerChunkZ,
                          short storageIndex, short subLevelIndex, double x, double y, double z) {
        dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer pointer(ChunkPos chunkPos) {
            return new dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer(
                    chunkPos, storageIndex, subLevelIndex);
        }
    }
}
