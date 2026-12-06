package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public record UniverseSyncPayload(long catalogRevision, long serverGameTime, int chunkIndex,
                                  int chunkCount, byte[] catalogChunk) implements CustomPacketPayload {
    public static final int MAX_CHUNK_BYTES = 900_000;
    public static final int MAX_CATALOG_BYTES = 64 * 1024 * 1024;
    private static final int MAX_CHUNKS = (MAX_CATALOG_BYTES + MAX_CHUNK_BYTES - 1) / MAX_CHUNK_BYTES;
    public static final Type<UniverseSyncPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "universe_sync"));

    public static final StreamCodec<FriendlyByteBuf, UniverseSyncPayload> STREAM_CODEC =
            StreamCodec.of(UniverseSyncPayload::write, UniverseSyncPayload::read);

    public UniverseSyncPayload {
        if (chunkCount < 1 || chunkCount > MAX_CHUNKS || chunkIndex < 0 || chunkIndex >= chunkCount) {
            throw new IllegalArgumentException("invalid universe sync chunk index or count");
        }
        if (catalogChunk.length == 0 || catalogChunk.length > MAX_CHUNK_BYTES) {
            throw new IllegalArgumentException("invalid universe sync chunk size " + catalogChunk.length);
        }
        catalogChunk = catalogChunk.clone();
    }

    @Override
    public byte[] catalogChunk() {
        return catalogChunk.clone();
    }

    public static List<UniverseSyncPayload> split(long catalogRevision, long serverGameTime, byte[] catalog) {
        if (catalog.length == 0 || catalog.length > MAX_CATALOG_BYTES) {
            throw new IllegalArgumentException("invalid universe catalog size " + catalog.length);
        }
        int chunkCount = (catalog.length + MAX_CHUNK_BYTES - 1) / MAX_CHUNK_BYTES;
        List<UniverseSyncPayload> chunks = new ArrayList<>(chunkCount);
        for (int index = 0; index < chunkCount; index++) {
            int start = index * MAX_CHUNK_BYTES;
            int end = Math.min(catalog.length, start + MAX_CHUNK_BYTES);
            chunks.add(new UniverseSyncPayload(catalogRevision, serverGameTime, index, chunkCount,
                    Arrays.copyOfRange(catalog, start, end)));
        }
        return List.copyOf(chunks);
    }

    private static void write(FriendlyByteBuf buffer, UniverseSyncPayload payload) {
        buffer.writeVarLong(payload.catalogRevision());
        buffer.writeLong(payload.serverGameTime());
        buffer.writeVarInt(payload.chunkIndex());
        buffer.writeVarInt(payload.chunkCount());
        buffer.writeByteArray(payload.catalogChunk);
    }

    private static UniverseSyncPayload read(FriendlyByteBuf buffer) {
        long revision = buffer.readVarLong();
        long gameTime = buffer.readLong();
        int index = buffer.readVarInt();
        int count = buffer.readVarInt();
        byte[] data = buffer.readByteArray(MAX_CHUNK_BYTES);
        return new UniverseSyncPayload(revision, gameTime, index, count, data);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
