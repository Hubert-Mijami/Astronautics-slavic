package com.encdata.astronautics.content.blocks.navigation_table;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.network.NavigationTableAccessPayload;
import com.encdata.astronautics.space.SpaceShipIntegration;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@EventBusSubscriber(modid = Astronautics.MOD_ID, bus = EventBusSubscriber.Bus.GAME)
public final class NavigationTableAccess {
    private static final long FRESH_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final ConcurrentHashMap<UUID, ConcurrentHashMap<BlockPos, Long>> TABLE_HEARTBEATS =
            new ConcurrentHashMap<>();
    private static final Map<UUID, Boolean> LAST_SENT_ACCESS = new HashMap<>();

    private NavigationTableAccess() {}

    public static void mark(UUID ship, BlockPos pos) {
        TABLE_HEARTBEATS.compute(ship, (ignored, tables) -> {
            if (tables == null) tables = new ConcurrentHashMap<>();
            tables.put(pos.immutable(), System.nanoTime());
            return tables;
        });
    }

    public static void unmark(UUID ship, BlockPos pos) {
        TABLE_HEARTBEATS.computeIfPresent(ship, (ignored, tables) -> {
            tables.remove(pos);
            return tables.isEmpty() ? null : tables;
        });
    }

    public static boolean shipHasNavigationTable(UUID ship) {
        ConcurrentHashMap<BlockPos, Long> tables = TABLE_HEARTBEATS.get(ship);
        if (tables == null) return false;
        long now = System.nanoTime();
        for (long seen : tables.values()) {
            if (now - seen <= FRESH_NANOS) return true;
        }
        return false;
    }

    public static void clear() {
        TABLE_HEARTBEATS.clear();
        LAST_SENT_ACCESS.clear();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 5 != 0) return;
        long now = System.nanoTime();
        TABLE_HEARTBEATS.keySet().forEach(ship -> TABLE_HEARTBEATS.computeIfPresent(ship, (ignored, tables) -> {
            tables.entrySet().removeIf(entry -> now - entry.getValue() > FRESH_NANOS);
            return tables.isEmpty() ? null : tables;
        }));
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            boolean has = false;
            try {
                if (SpaceShipIntegration.containing(player) instanceof ServerSubLevel ship) {
                    has = shipHasNavigationTable(ship.getUniqueId());
                }
            } catch (RuntimeException ignored) {
                has = false;
            }
            Boolean last = LAST_SENT_ACCESS.get(player.getUUID());
            if (last == null || last != has) {
                LAST_SENT_ACCESS.put(player.getUUID(), has);
                PacketDistributor.sendToPlayer(player, new NavigationTableAccessPayload(has));
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_SENT_ACCESS.remove(event.getEntity().getUUID());
    }
}
