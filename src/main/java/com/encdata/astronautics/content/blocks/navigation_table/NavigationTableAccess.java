package com.encdata.astronautics.content.blocks.navigation_table;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.network.NavigationTableAccessPayload;
import com.encdata.astronautics.space.SpaceShipIntegration;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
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

@EventBusSubscriber(modid = Astronautics.MOD_ID, bus = EventBusSubscriber.Bus.GAME)
public final class NavigationTableAccess {
    private static final long FRESH_MILLIS = 3000L;
    private static final Map<UUID, Long> SEEN = new ConcurrentHashMap<>();
    private static final Map<UUID, Boolean> SENT = new HashMap<>();

    private NavigationTableAccess() {}

    public static void mark(UUID ship) {
        SEEN.put(ship, System.currentTimeMillis());
    }

    public static boolean shipHasNavigationTable(UUID ship) {
        Long seen = SEEN.get(ship);
        return seen != null && System.currentTimeMillis() - seen <= FRESH_MILLIS;
    }

    public static void clear() {
        SEEN.clear();
        SENT.clear();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 5 != 0) return;
        long now = System.currentTimeMillis();
        SEEN.values().removeIf(seen -> now - seen > 60000L);
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            boolean has = false;
            try {
                if (SpaceShipIntegration.containing(player) instanceof ServerSubLevel ship) {
                    has = shipHasNavigationTable(ship.getUniqueId());
                }
            } catch (RuntimeException ignored) {
                has = false;
            }
            Boolean last = SENT.get(player.getUUID());
            if (last == null || last != has) {
                SENT.put(player.getUUID(), has);
                PacketDistributor.sendToPlayer(player, new NavigationTableAccessPayload(has));
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SENT.remove(event.getEntity().getUUID());
    }
}
