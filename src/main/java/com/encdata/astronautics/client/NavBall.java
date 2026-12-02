package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

final class NavBall {
    private static final int RES = 192;
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "navball_dynamic");
    private static DynamicTexture texture;

    static final int STABILITY = 0, PROGRADE = 1, RETROGRADE = 2, NORMAL = 3, ANTINORMAL = 4,
            RADIAL_OUT = 5, RADIAL_IN = 6;
    static final int[] COLORS = {0xFFFFFFFF, 0xFFFFD23F, 0xFFFFD23F, 0xFFC27CFF, 0xFFC27CFF, 0xFF5CD6FF, 0xFF5CD6FF};

    private static final int OUTLINE = 0xFF0A0C10;
    private static final int CRAFT = 0xFFFF9F1C;
    private static final double BALL_RADIUS = 0.86;
    private static NavigationTelemetry.Attitude renderedAttitude;

    private NavBall() {}

    private static void ensure() {
        if (texture == null) {
            texture = new DynamicTexture(RES, RES, true);
            texture.setFilter(true, false);
            Minecraft.getInstance().getTextureManager().register(TEXTURE, texture);
        }
    }

    private static int abgr(int a, int r, int g, int b) {
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(1, v);
    }

    private static int clamp255(double v) {
        return v < 0 ? 0 : Math.min(255, (int) v);
    }

    static void draw(GuiGraphics g, int left, int top, int size, NavigationTelemetry.Attitude attitude,
                     Vec3 velocity, Vec3 radial) {
        ensure();
        NativeImage image = texture.getPixels();
        if (image == null) return;
        if (!attitude.equals(renderedAttitude)) {
            Vec3 right = attitude.right();
            Vec3 up = attitude.up();
            Vec3 forward = attitude.forward();
            double half = RES / 2.0;
            for (int j = 0; j < RES; j++) {
                for (int i = 0; i < RES; i++) {
                    double x = (i + 0.5 - half) / half;
                    double y = -(j + 0.5 - half) / half;
                    double r = Math.sqrt(x * x + y * y);
                    if (r > 1.0) {
                        image.setPixelRGBA(i, j, 0);
                        continue;
                    }
                    int a = (int) (clamp01((1.0 - r) / 0.012) * 255);
                    if (r > BALL_RADIUS + 0.012) {
                        double t = (r - BALL_RADIUS) / (1.0 - BALL_RADIUS);
                        double angle = Math.atan2(y, x);
                        double lightFactor = 0.55 + 0.35 * Math.cos(angle - 2.2) * (t < 0.5 ? 1 : -0.6);
                        double bevel = t < 0.12 || t > 0.88 ? 0.45 : 1.0;
                        int v = (int) (clamp01(lightFactor * bevel) * 150 + 25);
                        image.setPixelRGBA(i, j, abgr(a, v, v + 4, v + 12));
                        continue;
                    }
                    double xs = x / BALL_RADIUS;
                    double ys = y / BALL_RADIUS;
                    double rs = Math.sqrt(xs * xs + ys * ys);
                    double z = Math.sqrt(Math.max(0, 1 - rs * rs));
                    double dx = right.x * xs + up.x * ys + forward.x * z;
                    double dy = right.y * xs + up.y * ys + forward.y * z;
                    double dz = right.z * xs + up.z * ys + forward.z * z;
                    double lat = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, dy))));
                    double lon = Math.toDegrees(Math.atan2(dx, -dz));
                    double al = Math.abs(lat) / 90.0;
                    double cr;
                    double cg;
                    double cb;
                    if (lat >= 0) {
                        cr = 36 + 22 * al;
                        cg = 110 + 45 * al;
                        cb = 205 + 25 * al;
                    } else {
                        cr = 128 - 52 * al;
                        cg = 78 - 28 * al;
                        cb = 40 - 14 * al;
                    }
                    double line = 0;
                    if (Math.abs(lat - 10 * Math.round(lat / 10.0)) < 0.45) line = Math.max(line, 0.42);
                    double cosLat = Math.max(0.12, Math.cos(Math.toRadians(lat)));
                    if (Math.abs(lon - 30 * Math.round(lon / 30.0)) * cosLat < 0.45) line = Math.max(line, 0.42);
                    if (Math.abs(lat) < 0.9) line = 1.0;
                    if (Math.abs(lat - 45) < 0.5 || Math.abs(lat + 45) < 0.5) line = Math.max(line, 0.6);
                    double lf = line * (0.35 + 0.65 * clamp01(z * 2.2));
                    cr += (255 - cr) * lf;
                    cg += (255 - cg) * lf;
                    cb += (255 - cb) * lf;
                    double shade = 0.50 + 0.50 * Math.pow(z, 0.6);
                    double spec = Math.pow(clamp01(0.8 * (-xs * 0.45 + ys * 0.55) + 0.6 * z - 0.55), 3) * 40;
                    image.setPixelRGBA(i, j, abgr(a, clamp255(cr * shade + spec), clamp255(cg * shade + spec),
                            clamp255(cb * shade + spec)));
                }
            }
            texture.upload();
            renderedAttitude = attitude;
        }
        g.blit(TEXTURE, left, top, size, size, 0, 0, RES, RES, RES, RES);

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

    static Vec3 direction(int mode, Vec3 velocity, Vec3 radial) {
        if (mode == RADIAL_OUT) return radial;
        if (mode == RADIAL_IN) return radial.scale(-1);
        if (velocity == null || velocity.length() < 1.0) return null;
        Vec3 v = velocity.normalize();
        Vec3 n = radial.cross(v);
        return switch (mode) {
            case PROGRADE -> v;
            case RETROGRADE -> v.scale(-1);
            case NORMAL -> n.length() > 1.0e-3 ? n.normalize() : null;
            case ANTINORMAL -> n.length() > 1.0e-3 ? n.normalize().scale(-1) : null;
            default -> null;
        };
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
