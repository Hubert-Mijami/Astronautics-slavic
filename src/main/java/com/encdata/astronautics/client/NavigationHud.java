package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.client.screens.NavigationCursorScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class NavigationHud {
    private static final int BALL = 62;
    private static final int ACT_SAS = 100;
    private static final int PANEL = 0xC712151B;
    private static final int EDGE = 0xFF4A5160;
    private static final int EDGE_DARK = 0xFF0E1015;
    private static final int GOOD = 0xFF6BFF8A;

    private record Hit(int x, int y, int w, int h, int action) {}

    private static final List<Hit> HITS = new ArrayList<>();

    private NavigationHud() {}

    @SubscribeEvent
    public static void onLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "navigation_hud"),
                NavigationHud::render);
    }

    public static boolean click(double mx, double my) {
        for (Hit hit : HITS) {
            if (mx >= hit.x && mx < hit.x + hit.w && my >= hit.y && my < hit.y + hit.h) {
                if (hit.action == ACT_SAS) {
                    NavigationControls.toggleSas();
                } else {
                    NavigationControls.mode = hit.action;
                    NavigationControls.sas = true;
                }
                return true;
            }
        }
        return false;
    }

    static void render(GuiGraphics g, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || !NavigationClientState.enabled()) {
            HITS.clear();
            return;
        }
        if (mc.screen != null && !(mc.screen instanceof NavigationCursorScreen)) {
            HITS.clear();
            return;
        }

        Font font = mc.font;
        int w = g.guiWidth();
        int h = g.guiHeight();
        NavigationTelemetry.Sample sample = NavigationTelemetry.sample(mc.player);

        HITS.clear();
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

        int cx0 = bx - 30;
        textButton(g, font, cx0, ballTop, "SAS", NavigationControls.sas, 0xFF3CE05A, ACT_SAS);
        int[][] grid = {{0, 1}, {2, 3}, {4, 5}, {6, -1}};
        for (int row = 0; row < grid.length; row++) {
            for (int col = 0; col < 2; col++) {
                if (grid[row][col] >= 0) {
                    iconButton(g, cx0 + col * 14, ballTop + 13 + row * 13, grid[row][col],
                            NavigationControls.sas && NavigationControls.mode == grid[row][col]);
                }
            }
        }
    }

    private static void iconButton(GuiGraphics g, int x, int y, int mode, boolean selected) {
        int color = NavBall.COLORS[mode];
        g.fill(x - 1, y - 1, x + 13, y + 13, 0xFF05080F);
        g.fill(x, y, x + 12, y + 12, selected ? color : 0xFF566073);
        g.fill(x + 1, y + 1, x + 11, y + 11, selected ? 0xFF1B2230 : 0xFF141A26);
        NavBall.icon(g, mode, x + 6, y + 6, 2, selected ? color : (color & 0x00FFFFFF) | 0xE0000000);
        HITS.add(new Hit(x, y, 12, 12, mode));
    }

    private static void textButton(GuiGraphics g, Font font, int x, int y, String label, boolean on, int lit,
                                   int action) {
        g.fill(x - 1, y - 1, x + 13, y + 11, 0xFF05080F);
        g.fill(x, y, x + 12, y + 10, on ? lit : 0xFF566073);
        g.fill(x + 1, y + 1, x + 11, y + 9, on ? 0xFF0C2A18 : 0xFF141A26);
        g.pose().pushPose();
        g.pose().translate(x + 6, y + 2.5, 0);
        g.pose().scale(0.55F, 0.55F, 1F);
        g.drawString(font, label, -font.width(label) / 2, 0, on ? lit : 0xFFB8C2D6, false);
        g.pose().popPose();
        HITS.add(new Hit(x, y, 12, 10, action));
    }

    private static void panel(GuiGraphics g, int x0, int y0, int x1, int y1) {
        g.fill(x0 - 2, y0 - 2, x1 + 2, y1 + 2, EDGE_DARK);
        g.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, EDGE);
        g.fill(x0, y0, x1, y1, PANEL);
    }
}
