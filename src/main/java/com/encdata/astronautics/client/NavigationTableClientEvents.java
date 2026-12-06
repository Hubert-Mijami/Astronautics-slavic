package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.client.screens.NavigationTableScreen;
import com.encdata.astronautics.network.UniverseSyncStore;
import com.encdata.astronautics.registry.AstronauticsBlocks;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class NavigationTableClientEvents {
    private static boolean hasNetworkSession;
    private static boolean remoteServer;

    private NavigationTableClientEvents() {}

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide
                && event.getLevel().getBlockState(event.getPos()).is(AstronauticsBlocks.NAVIGATION_TABLE.get())) {
            NavigationTableScreen.open();
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        NavigationTelemetry.tick(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        hasNetworkSession = true;
        remoteServer = Minecraft.getInstance().getSingleplayerServer() == null;
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (hasNetworkSession && remoteServer) {
            UniverseSyncStore.clear();
        } else {
            UniverseSyncStore.resetConnection();
        }
        hasNetworkSession = false;
        remoteServer = false;
        NavigationClientState.reset();
        NavigationTelemetry.reset();
    }
}
