package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.client.screens.NavigationCursorScreen;
import com.encdata.astronautics.network.NavigationControlPayload;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

public final class NavigationControls {
    public static final KeyMapping SAS_TOGGLE = new KeyMapping("key.astronautics.sas",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_T, "key.categories.astronautics");
    public static final KeyMapping FREE_CURSOR = new KeyMapping("key.astronautics.hud_cursor",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, "key.categories.astronautics");

    static boolean sas;
    static int mode;

    private static NavigationControlPayload last;
    private static int sinceSend;

    private NavigationControls() {}

    static void toggleSas() {
        sas = !sas;
        message(Component.translatable(sas ? "gui.astronautics.sas.on" : "gui.astronautics.sas.off"));
    }

    private static void message(Component text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(text, true);
    }

    static void reset() {
        sas = false;
        mode = 0;
        last = null;
        sinceSend = 0;
    }

    @EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Register {
        @SubscribeEvent
        public static void onRegister(RegisterKeyMappingsEvent event) {
            event.register(SAS_TOGGLE);
            event.register(FREE_CURSOR);
        }
    }

    @EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
    public static final class Tick {
        @SubscribeEvent
        public static void onTick(ClientTickEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            NavigationTelemetry.tick(mc);
            boolean access = NavigationClientState.enabled();
            while (FREE_CURSOR.consumeClick()) {
                if (mc.screen == null && access) mc.setScreen(new NavigationCursorScreen());
            }
            while (SAS_TOGGLE.consumeClick()) {
                if (mc.screen == null && access) toggleSas();
            }
            NavigationTelemetry.Sample sample = NavigationTelemetry.sample(mc.player);
            boolean active = sas && access;
            Vec3 direction = active && mode > 0
                    ? NavBall.direction(mode, sample.velocity(), sample.radial()) : null;
            NavigationControlPayload now = new NavigationControlPayload(active,
                    direction == null ? 0 : mode,
                    direction == null ? Vec3.ZERO : direction,
                    sample.attitude().forward());
            boolean changed = last == null || last.sas() != now.sas() || last.mode() != now.mode();
            if (changed || (active && ++sinceSend >= 10)) {
                if (active || (last != null && last.sas())) PacketDistributor.sendToServer(now);
                last = now;
                sinceSend = 0;
            }
        }
    }
}
