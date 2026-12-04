package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class NavigationHud {
    private static final int BALL = 62;
    private static final int PANEL = 0xC712151B;
    private static final int EDGE = 0xFF4A5160;
    private static final int EDGE_DARK = 0xFF0E1015;
    private static final int GOOD = 0xFF6BFF8A;

    private NavigationHud() {}

    @SubscribeEvent
    public static void onLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "navigation_hud"),
                NavigationHud::render);
    }

    static void render(GuiGraphics g, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || !NavigationClientState.enabled() || mc.screen != null) return;

        Font font = mc.font;
        int w = g.guiWidth();
        int h = g.guiHeight();
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        NavigationTelemetry.Sample sample = NavigationTelemetry.sample(mc.player, partialTick);

        int ballBottom = h - 42;
        int ballTop = ballBottom - BALL;
        int bx = (w - BALL) / 2;

        String text = String.format("%,.1f m/s   %03d°", sample.velocity().length(),
                sample.attitude().headingDegrees());
        int tw = font.width(text) + 8;
        int tx = bx + (BALL - tw) / 2;
        panel(g, tx, ballTop - 13, tx + tw, ballTop - 2);
        g.drawString(font, text, tx + 4, ballTop - 10, GOOD, false);

        NavBall.draw(g, bx, ballTop, BALL, sample.attitude(), sample.velocity(), sample.radial());
    }

    private static void panel(GuiGraphics g, int x0, int y0, int x1, int y1) {
        g.fill(x0 - 2, y0 - 2, x1 + 2, y1 + 2, EDGE_DARK);
        g.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, EDGE);
        g.fill(x0, y0, x1, y1, PANEL);
    }
}
