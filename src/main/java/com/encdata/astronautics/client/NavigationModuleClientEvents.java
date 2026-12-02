package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.client.screens.NavigationModuleScreen;
import com.encdata.astronautics.registry.AstronauticsBlocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class NavigationModuleClientEvents {
    private NavigationModuleClientEvents() {}

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide
                && event.getLevel().getBlockState(event.getPos()).is(AstronauticsBlocks.NAVIGATION_MODULE.get())) {
            NavigationModuleScreen.open();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        NavigationClientState.reset();
        NavigationControls.reset();
        NavigationTelemetry.reset();
    }
}
