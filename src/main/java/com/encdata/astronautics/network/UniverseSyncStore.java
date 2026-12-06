package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceCatalog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public final class UniverseSyncStore {
    private static long revision = -1L;
    private static long serverGameTime;
    private static long receivedClientGameTime;
    private static PendingCatalog pendingCatalog;

    private UniverseSyncStore() {}

    public static void accept(UniverseSyncPayload payload, long clientGameTime, RegistryAccess registryAccess) {
        if (payload.catalogRevision() < revision) return;
        if (pendingCatalog == null || !pendingCatalog.matches(payload)) {
            pendingCatalog = new PendingCatalog(payload);
        }
        if (!pendingCatalog.add(payload)) {
            Astronautics.LOGGER.error("universe sync exceeded the maximum catalog size");
            pendingCatalog = null;
            return;
        }
        if (!pendingCatalog.complete()) return;

        PendingCatalog complete = pendingCatalog;
        pendingCatalog = null;
        apply(complete.bytes(), payload.catalogRevision(), payload.serverGameTime(), clientGameTime,
                registryAccess);
    }

    private static void apply(byte[] data, long catalogRevision, long gameTime, long clientGameTime,
                              RegistryAccess registryAccess) {
        try {
            JsonArray galaxyData = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonArray();
            var galaxies = new HashMap<ResourceLocation, GalaxyData>();
            for (JsonElement json : galaxyData) {
                GalaxyData galaxy = GalaxyData.decode(json);
                if (galaxies.putIfAbsent(galaxy.id(), galaxy) != null) {
                    throw new IllegalArgumentException("duplicate synchronized galaxy id " + galaxy.id());
                }
            }
            SpaceCatalog.replaceFromNetwork(galaxies, registryAccess);
        } catch (RuntimeException exception) {
            Astronautics.LOGGER.error("could not apply synchronized universe catalog", exception);
            return;
        }
        revision = catalogRevision;
        serverGameTime = gameTime;
        receivedClientGameTime = clientGameTime;
        Astronautics.LOGGER.info("applied universe sync with {} galaxies and {} celestial bodies",
                SpaceCatalog.galaxies().size(), SpaceCatalog.bodyIds().size());
    }

    public static long gameTime(long clientGameTime) {
        return serverGameTime + (clientGameTime - receivedClientGameTime);
    }

    public static void clear() {
        resetConnection();
        SpaceCatalog.clear();
    }

    public static void resetConnection() {
        revision = -1L;
        serverGameTime = 0L;
        receivedClientGameTime = 0L;
        pendingCatalog = null;
    }

    private static final class PendingCatalog {
        private final long revision;
        private final long gameTime;
        private final byte[][] chunks;
        private int chunkCount;
        private int byteCount;

        private PendingCatalog(UniverseSyncPayload firstChunk) {
            revision = firstChunk.catalogRevision();
            gameTime = firstChunk.serverGameTime();
            chunks = new byte[firstChunk.chunkCount()][];
            chunkCount = 0;
        }

        private boolean matches(UniverseSyncPayload payload) {
            return revision == payload.catalogRevision() && gameTime == payload.serverGameTime()
                    && chunks.length == payload.chunkCount();
        }

        private boolean add(UniverseSyncPayload payload) {
            int index = payload.chunkIndex();
            if (chunks[index] != null) return true;
            byte[] bytes = payload.catalogChunk();
            if ((long) byteCount + bytes.length > UniverseSyncPayload.MAX_CATALOG_BYTES) return false;
            chunks[index] = bytes;
            byteCount += bytes.length;
            chunkCount++;
            return true;
        }

        private boolean complete() {
            return chunkCount == chunks.length;
        }

        private byte[] bytes() {
            ByteArrayOutputStream output = new ByteArrayOutputStream(byteCount);
            for (byte[] chunk : chunks) output.writeBytes(chunk);
            return output.toByteArray();
        }
    }
}
