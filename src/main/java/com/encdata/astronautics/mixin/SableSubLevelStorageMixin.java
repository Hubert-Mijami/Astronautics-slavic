package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.SpaceShipStorageIo;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunk;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelStorage;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;

import java.io.IOException;

@Mixin(value = SubLevelStorage.class, remap = false)
public abstract class SableSubLevelStorageMixin {
    @WrapMethod(method = "attemptLoadHoldingChunk")
    private SubLevelHoldingChunk astronautics$readHoldingChunk(ChunkPos chunkPos,
                                                               Operation<SubLevelHoldingChunk> original) {
        SpaceShipStorageIo.lockRead();
        try {
            return original.call(chunkPos);
        } finally {
            SpaceShipStorageIo.unlockRead();
        }
    }

    @WrapMethod(method = "attemptLoadSubLevel")
    private SubLevelData astronautics$readSubLevel(ChunkPos chunkPos, SavedSubLevelPointer pointer,
                                                   Operation<SubLevelData> original) {
        SpaceShipStorageIo.lockRead();
        try {
            return original.call(chunkPos, pointer);
        } finally {
            SpaceShipStorageIo.unlockRead();
        }
    }

    @WrapMethod(method = "attemptSaveHoldingChunk")
    private void astronautics$writeHoldingChunk(ChunkPos chunkPos, SubLevelHoldingChunk holdingChunk,
                                                 Operation<Void> original) {
        SpaceShipStorageIo.lockWrite();
        try {
            original.call(chunkPos, holdingChunk);
        } finally {
            SpaceShipStorageIo.unlockWrite();
        }
    }

    @WrapMethod(method = "attemptSaveSubLevel(Lnet/minecraft/world/level/ChunkPos;Ldev/ryanhcode/sable/sublevel/storage/serialization/SubLevelData;)Ldev/ryanhcode/sable/sublevel/storage/holding/GlobalSavedSubLevelPointer;")
    private GlobalSavedSubLevelPointer astronautics$writeNewSubLevel(ChunkPos chunkPos, SubLevelData subLevel,
                                                                      Operation<GlobalSavedSubLevelPointer> original) {
        SpaceShipStorageIo.lockWrite();
        try {
            return original.call(chunkPos, subLevel);
        } finally {
            SpaceShipStorageIo.unlockWrite();
        }
    }

    @WrapMethod(method = "attemptSaveSubLevel(Ldev/ryanhcode/sable/sublevel/storage/holding/GlobalSavedSubLevelPointer;Ldev/ryanhcode/sable/sublevel/storage/serialization/SubLevelData;)V")
    private void astronautics$writeExistingSubLevel(GlobalSavedSubLevelPointer pointer, SubLevelData subLevel,
                                                     Operation<Void> original) {
        SpaceShipStorageIo.lockWrite();
        try {
            original.call(pointer, subLevel);
        } finally {
            SpaceShipStorageIo.unlockWrite();
        }
    }

    @WrapMethod(method = "flush")
    private void astronautics$flush(Operation<Void> original) throws IOException {
        SpaceShipStorageIo.lockWrite();
        try {
            original.call();
        } finally {
            SpaceShipStorageIo.unlockWrite();
        }
    }

    @WrapMethod(method = "close")
    private void astronautics$close(Operation<Void> original) throws IOException {
        SpaceShipStorageIo.lockWrite();
        try {
            original.call();
        } finally {
            SpaceShipStorageIo.unlockWrite();
        }
    }
}
