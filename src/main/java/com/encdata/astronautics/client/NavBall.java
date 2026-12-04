package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;

import java.nio.IntBuffer;

import static org.lwjgl.opengl.GL33C.*;

final class NavBall {
    private static final ResourceLocation SHADER =
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "navball");
    private static final double BALL_RADIUS = 0.86;
    private static final IntBuffer VIEWPORT = BufferUtils.createIntBuffer(4);

    static final int PROGRADE = 0, RETROGRADE = 1, NORMAL = 2, ANTINORMAL = 3,
            RADIAL_OUT = 4, RADIAL_IN = 5;
    static final int[] COLORS = {0xFFFFD23F, 0xFFFFD23F, 0xFFC27CFF, 0xFFC27CFF, 0xFF5CD6FF, 0xFF5CD6FF};

    private static final int OUTLINE = 0xFF0A0C10;
    private static final int CRAFT = 0xFFFF9F1C;
    private static int vertexArray;
    private static boolean warnedMissingShader;

    private NavBall() {}

    static void draw(GuiGraphics g, int left, int top, int size, NavigationTelemetry.Attitude attitude,
                     Vec3 velocity, Vec3 radial) {
        renderSphere(g, left, top, size, attitude);

        int cx = left + size / 2;
        int cy = top + size / 2;
        int radius = (int) (size / 2.0 * BALL_RADIUS * 0.86);
        if (velocity != null && velocity.length() > 1.0) {
            Vec3 v = velocity.normalize();
            Vec3 n = radial.cross(v);
            marker(g, cx, cy, radius, v, attitude, PROGRADE);
            marker(g, cx, cy, radius, v.scale(-1), attitude, RETROGRADE);
            if (n.length() > 1.0e-3) {
                Vec3 nn = n.normalize();
                marker(g, cx, cy, radius, nn, attitude, NORMAL);
                marker(g, cx, cy, radius, nn.scale(-1), attitude, ANTINORMAL);
            }
        }
        marker(g, cx, cy, radius, radial, attitude, RADIAL_OUT);
        marker(g, cx, cy, radius, radial.scale(-1), attitude, RADIAL_IN);

        int s = Math.max(1, size / 48);
        g.fill(cx - 5 * s, cy - s - 1, cx - 2 * s, cy + s + 1, OUTLINE);
        g.fill(cx + 2 * s, cy - s - 1, cx + 5 * s, cy + s + 1, OUTLINE);
        g.fill(cx - 5 * s + 1, cy - s, cx - 2 * s - 1, cy + s, CRAFT);
        g.fill(cx + 2 * s + 1, cy - s, cx + 5 * s - 1, cy + s, CRAFT);
        g.fill(cx - 2 * s, cy - 1, cx + 2 * s, cy + s + 2, OUTLINE);
        g.fill(cx - 2 * s + 1, cy, cx + 2 * s - 1, cy + s + 1, CRAFT);
        g.fill(cx - 1, cy - s - 1, cx + 1, cy, CRAFT);
    }

    private static void renderSphere(GuiGraphics g, int left, int top, int size,
                                     NavigationTelemetry.Attitude attitude) {
        RenderSystem.assertOnRenderThread();
        g.flush();
        ShaderProgram shader = VeilRenderSystem.setShader(SHADER);
        if (shader == null) {
            if (!warnedMissingShader) {
                Astronautics.LOGGER.warn("Navball shader unavailable");
                warnedMissingShader = true;
            }
            return;
        }

        VIEWPORT.clear();
        glGetIntegerv(GL_VIEWPORT, VIEWPORT);
        int oldX = VIEWPORT.get(0);
        int oldY = VIEWPORT.get(1);
        int oldWidth = VIEWPORT.get(2);
        int oldHeight = VIEWPORT.get(3);
        int oldVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int oldProgram = glGetInteger(GL_CURRENT_PROGRAM);
        boolean depth = glIsEnabled(GL_DEPTH_TEST);
        boolean cull = glIsEnabled(GL_CULL_FACE);
        boolean blend = glIsEnabled(GL_BLEND);
        boolean depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
        int srcRgb = glGetInteger(GL_BLEND_SRC_RGB);
        int dstRgb = glGetInteger(GL_BLEND_DST_RGB);
        int srcAlpha = glGetInteger(GL_BLEND_SRC_ALPHA);
        int dstAlpha = glGetInteger(GL_BLEND_DST_ALPHA);

        try {
            int guiWidth = Math.max(1, g.guiWidth());
            int guiHeight = Math.max(1, g.guiHeight());
            int viewportLeft = oldX + (int) Math.floor(left * (double) oldWidth / guiWidth);
            int viewportRight = oldX + (int) Math.ceil((left + size) * (double) oldWidth / guiWidth);
            int viewportTop = oldY + oldHeight
                    - (int) Math.floor(top * (double) oldHeight / guiHeight);
            int viewportBottom = oldY + oldHeight
                    - (int) Math.ceil((top + size) * (double) oldHeight / guiHeight);
            int viewportWidth = Math.max(1, viewportRight - viewportLeft);
            int viewportHeight = Math.max(1, viewportTop - viewportBottom);
            glViewport(viewportLeft, viewportBottom, viewportWidth, viewportHeight);

            if (vertexArray == 0) vertexArray = glGenVertexArrays();
            glBindVertexArray(vertexArray);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA,
                    GL_ONE, GL_ONE_MINUS_SRC_ALPHA);

            shader.bind();
            setBasis(shader, "Right", attitude.right());
            setBasis(shader, "Up", attitude.up());
            setBasis(shader, "Forward", attitude.forward());
            shader.getUniformSafe("BallRadius").setFloat((float) BALL_RADIUS);
            shader.getUniformSafe("RimPixelSize").setFloat(8.0f / viewportWidth);
            glDrawArrays(GL_TRIANGLES, 0, 3);
        } finally {
            glViewport(oldX, oldY, oldWidth, oldHeight);
            glBindVertexArray(oldVao);
            ShaderProgram.unbind();
            GlStateManager._glUseProgram(oldProgram);
            RenderSystem.blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            if (!blend) RenderSystem.disableBlend();
            if (depth) RenderSystem.enableDepthTest();
            if (cull) RenderSystem.enableCull();
            RenderSystem.depthMask(depthMask);
        }
    }

    private static void setBasis(ShaderProgram shader, String name, Vec3 vector) {
        shader.getUniformSafe(name).setVector((float) vector.x, (float) vector.y, (float) vector.z);
    }

    private static void marker(GuiGraphics g, int cx, int cy, int radius, Vec3 dir,
                               NavigationTelemetry.Attitude attitude, int kind) {
        double bx = dir.dot(attitude.right());
        double by = dir.dot(attitude.up());
        boolean front = dir.dot(attitude.forward()) >= 0;
        double length = Math.hypot(bx, by);
        if (!front) {
            if (length < 1.0e-6) {
                bx = 1;
                by = 0;
                length = 1;
            }
            bx /= length;
            by /= length;
        }
        int px = cx + (int) Math.round(bx * radius);
        int py = cy - (int) Math.round(by * radius);
        int color = COLORS[kind];
        if (!front) color = (color & 0x00FFFFFF) | 0x70000000;
        icon(g, kind, px, py, front ? 4 : 3, color);
    }

    static void icon(GuiGraphics g, int kind, int cx, int cy, int r, int color) {
        if (kind == NORMAL || kind == ANTINORMAL) {
            boolean upward = kind == NORMAL;
            for (int k = -r; k <= r; k++) {
                int row = upward ? k : -k;
                int w = (row + r) * r / (2 * r) + 1;
                g.fill(cx - w - 1, cy + k, cx + w + 2, cy + k + 1, OUTLINE);
            }
            for (int k = -r; k <= r; k++) {
                int row = upward ? k : -k;
                int w = (row + r) * r / (2 * r) + 1;
                int y = cy + k;
                if (k == r || k == -r) {
                    g.fill(cx - w, y, cx + w + 1, y + 1, color);
                } else {
                    g.fill(cx - w, y, cx - w + 1, y + 1, color);
                    g.fill(cx + w, y, cx + w + 1, y + 1, color);
                }
            }
            return;
        }
        ring(g, cx, cy, r + 1, OUTLINE);
        ring(g, cx, cy, r, color);
        switch (kind) {
            case PROGRADE -> {
                g.fill(cx - 1, cy - 1, cx + 1, cy + 1, color);
                g.fill(cx - r - 3, cy, cx - r + 1, cy + 1, color);
                g.fill(cx + r, cy, cx + r + 4, cy + 1, color);
                g.fill(cx, cy - r - 3, cx + 1, cy - r + 1, color);
            }
            case RETROGRADE -> {
                for (int k = -r / 2; k <= r / 2; k++) {
                    g.fill(cx + k, cy + k, cx + k + 1, cy + k + 1, color);
                    g.fill(cx + k, cy - k, cx + k + 1, cy - k + 1, color);
                }
            }
            case RADIAL_OUT -> {
                g.fill(cx - 1, cy - 1, cx + 1, cy + 1, color);
                g.fill(cx - r, cy, cx - 1, cy + 1, color);
                g.fill(cx + 1, cy, cx + r + 1, cy + 1, color);
                g.fill(cx, cy - r, cx + 1, cy - 1, color);
                g.fill(cx, cy + 1, cx + 1, cy + r + 1, color);
            }
            case RADIAL_IN -> {
                g.fill(cx - r / 2, cy, cx + r / 2 + 1, cy + 1, color);
                g.fill(cx, cy - r / 2, cx + 1, cy + r / 2 + 1, color);
            }
            default -> {
                g.fill(cx - r - 3, cy, cx - r + 1, cy + 1, color);
                g.fill(cx + r, cy, cx + r + 4, cy + 1, color);
                g.fill(cx - 1, cy - 1, cx + 1, cy + 1, color);
            }
        }
    }

    private static void ring(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int outer = (int) Math.round(Math.sqrt(Math.max(0, (double) r * r - (double) dy * dy)));
            int inner = (int) Math.round(Math.sqrt(Math.max(0, (r - 1.2) * (r - 1.2) - (double) dy * dy)));
            if (Math.abs(dy) >= r - 1) {
                g.fill(cx - outer, cy + dy, cx + outer + 1, cy + dy + 1, color);
            } else {
                g.fill(cx - outer, cy + dy, cx - inner + 1, cy + dy + 1, color);
                g.fill(cx + inner, cy + dy, cx + outer + 1, cy + dy + 1, color);
            }
        }
    }

}
