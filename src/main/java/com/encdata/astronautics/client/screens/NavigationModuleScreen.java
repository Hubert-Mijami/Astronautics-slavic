package com.encdata.astronautics.client.screens;

import com.encdata.astronautics.client.NavigationCelestialRenderer;
import com.encdata.astronautics.client.sky.BackgroundStarRenderer;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialPositionResolver;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.OrbitData;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import foundry.veil.api.client.render.CameraMatrices;
import foundry.veil.api.client.render.VeilRenderSystem;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Full-screen 3D map of every star, planet and moon, with orbits, textured spheres, rings and atmosphere glow. */
public final class NavigationModuleScreen extends Screen {
    private static final int PATH_SEGMENTS = 192;
    private static final int TEXT = 0xFFE8EDF7;
    private static final int DIM = 0xFF8D99B0;
    private static final int HERE = 0xFF4FD8E8;

    private record Node(ResourceLocation id, ResourceLocation parent, String name, String kind, boolean star,
                        double radius, SpaceVec3 pos, OrbitData orbit, CelestialBodyData body,
                        GalaxyData.StarData starData) {}

    private final List<Node> nodes = new ArrayList<>();
    private final Map<ResourceLocation, Node> byId = new HashMap<>();
    private final Map<ResourceLocation, ResourceLocation> galaxyByBody = new HashMap<>();
    private final Map<ResourceLocation, double[]> compactGalaxyCenters = new HashMap<>();
    private final List<double[]> hits = new ArrayList<>();
    private final Map<ResourceLocation, Double> moonScale = new HashMap<>();
    private static ResourceLocation savedFocus;
    private static boolean savedView;
    private static double savedYaw;
    private static double savedPitch;
    private static double savedPpu;
    private int focus;
    private double yaw = 0.6;
    private double pitch = 0.45;
    private double ppu = 1.0e-3;
    private double cameraDistance = 1.0;
    private double farPlane = 100.0;
    private double focalLength;
    private double fx;
    private double fy;
    private double fz;
    private double dragTotal;
    private ResourceLocation here;
    private int cx;
    private int cy;

    private NavigationModuleScreen() {
        super(Component.translatable("block.astronautics.navigation_module"));
    }

    public static void open() {
        Minecraft.getInstance().setScreen(new NavigationModuleScreen());
    }

    @Override
    protected void init() {
        cx = width / 2;
        cy = height / 2;
        if (nodes.isEmpty()) {
            collect(worldTimeDays());
            int saved = -1;
            if (savedFocus != null) {
                for (int i = 0; i < nodes.size(); i++) {
                    if (nodes.get(i).id().equals(savedFocus)) saved = i;
                }
            }
            if (saved >= 0 && savedView) {
                focus = saved;
                yaw = savedYaw;
                pitch = savedPitch;
                ppu = savedPpu;
            } else {
                focusOnHere();
                fitView();
            }
        }
    }

    @Override
    public void removed() {
        if (!nodes.isEmpty()) {
            savedFocus = nodes.get(Math.min(focus, nodes.size() - 1)).id();
            savedYaw = yaw;
            savedPitch = pitch;
            savedPpu = ppu;
            savedView = true;
        }
        super.removed();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0xFF000000);
        BackgroundStarRenderer.renderNavigationBackground(g, width, height, (float) yaw, (float) pitch);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------ data

    private double worldTimeDays() {
        return Minecraft.getInstance().level == null ? 0.0
                : Minecraft.getInstance().level.getDayTime() / 24000.0;
    }

    private void collect(double days) {
        nodes.clear();
        byId.clear();
        moonScale.clear();
        here = null;
        if (Minecraft.getInstance().level != null) {
            here = SpaceCatalog.bodyForDimension(Minecraft.getInstance().level.dimension())
                    .map(CelestialBodyData::id).orElse(null);
        }
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            Map<ResourceLocation, SpaceVec3> positions = CelestialPositionResolver.resolve(galaxy, days);
            for (GalaxyData.StarData star : galaxy.stars()) {
                SpaceVec3 pos = positions.get(star.id());
                if (pos == null) continue;
                add(new Node(star.id(), null, star.name(), "star", true, star.radius(), pos, null, null,
                        star));
                addBodies(star.bodies(), star.id(), true, positions);
            }
        }
    }

    private void addBodies(List<CelestialBodyData> bodies, ResourceLocation parent, boolean parentIsStar,
                           Map<ResourceLocation, SpaceVec3> positions) {
        for (CelestialBodyData body : bodies) {
            SpaceVec3 pos = positions.get(body.id());
            if (pos == null) continue;
            if (!parentIsStar && body.orbit().isPresent() && byId.get(parent) != null) {
                double k = moonFactor(byId.get(parent), body.orbit().get());
                moonScale.put(body.id(), k);
                SpaceVec3 center = byId.get(parent).pos();
                pos = center.add(pos.subtract(center).scale(k));
            }
            add(new Node(body.id(), parent, body.name(), parentIsStar ? "planet" : "moon", false, body.radius(),
                    pos, body.orbit().orElse(null), body, null));
            addBodies(body.bodies(), body.id(), false, positions);
        }
    }

    private double moonFactor(Node parent, OrbitData orbit) {
        if (parent.orbit() == null) return 1.0;
        double cap = parent.orbit().distance() * 0.18;
        double reach = orbit.distance() * (1.0 + orbit.eccentricity());
        return reach <= cap ? 1.0 : cap / reach;
    }

    private void add(Node node) {
        nodes.add(node);
        byId.put(node.id(), node);
    }

    private void refreshPositions(double days) {
        List<Node> old = new ArrayList<>(nodes);
        int keep = focus;
        collect(days);
        focus = Math.min(keep, Math.max(0, nodes.size() - 1));
        if (old.size() != nodes.size()) focus = 0;
    }

    private void focusOnHere() {
        int index = 0;
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).id().equals(here)) index = i;
        }
        setFocus(index);
    }

    private void setFocus(int index) {
        if (nodes.isEmpty()) return;
        focus = Math.floorMod(index, nodes.size());
    }

    private void fitView() {
        if (nodes.isEmpty()) return;
        Node node = nodes.get(Math.min(focus, nodes.size() - 1));
        double reach = node.radius() * 3.0;
        for (Node other : nodes) {
            if (node.id().equals(other.parent()) && other.orbit() != null) {
                reach = Math.max(reach, other.orbit().distance() * moonScale.getOrDefault(other.id(), 1.0) * (1.0 + other.orbit().eccentricity()));
            }
        }
        if (node.orbit() != null && reach <= node.radius() * 3.0) reach = node.orbit().distance() * 0.1;
        ppu = Math.min(width, height) * 0.5 * 0.82 / Math.max(reach, 1.0);
    }

    // ------------------------------------------------------------ projection

    private double[] rot(double x, double y, double z) {
        double cyaw = Math.cos(yaw);
        double syaw = Math.sin(yaw);
        double x1 = x * cyaw + z * syaw;
        double z1 = -x * syaw + z * cyaw;
        double cp = Math.cos(pitch);
        double sp = Math.sin(pitch);
        return new double[]{x1, y * cp - z1 * sp, y * sp + z1 * cp};
    }

    private double[] project(SpaceVec3 p) {
        double[] r = rot(p.x(), p.y(), p.z());
        double depth = cameraDistance - (r[2] - fz);
        if (depth <= 0.05) return new double[]{Double.NaN, Double.NaN, depth};
        double scale = focalLength / depth;
        return new double[]{cx + (r[0] - fx) * scale, cy - (r[1] - fy) * scale, depth};
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (nodes.isEmpty()) {
            renderBackground(g, mouseX, mouseY, partialTick);
            g.drawCenteredString(font, Component.translatable("gui.astronautics.navigation.empty"),
                    width / 2, height / 2, DIM);
            return;
        }
        double currentWorldDays = worldTimeDays();
        refreshPositions(currentWorldDays);
        Node focused = nodes.get(focus);
        double[] fr = rot(focused.pos().x(), focused.pos().y(), focused.pos().z());
        fx = fr[0];
        fy = fr[1];
        fz = fr[2];
        focalLength = height * 0.5 / Math.tan(Math.toRadians(75.0) * 0.5);
        cameraDistance = focalLength / Math.max(ppu, 1.0e-9);
        updateGalaxyLod();
        double maxRange = 0.0;
        for (Node node : nodes) {
            SpaceVec3 relative = node.pos().subtract(focused.pos());
            maxRange = Math.max(maxRange, Math.sqrt(relative.x() * relative.x()
                    + relative.y() * relative.y() + relative.z() * relative.z()) + node.radius());
        }
        farPlane = Math.max(cameraDistance * 2.0, cameraDistance + maxRange * 2.0 + 1.0);
        renderBackground(g, mouseX, mouseY, partialTick);
        hits.clear();

        drawOrbits(g, focused, false);

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) order.add(i);
        order.sort(Comparator.comparingDouble(i -> project(nodes.get(i).pos())[2]));
        renderCelestialScene(g, order, focused, currentWorldDays);
        for (int i : order) drawNodeMarker(g, i, nodes.get(i), focused);
        drawOrbits(g, focused, true);

        for (int i : order) drawLabel(g, i, nodes.get(i), focused);
        drawCompactGalaxyLabels(g);
        drawInfo(g, focused);
    }

    private void updateGalaxyLod() {
        galaxyByBody.clear();
        compactGalaxyCenters.clear();
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                galaxyByBody.put(star.id(), galaxy.id());
                mapGalaxyBodies(star.bodies(), galaxy.id());
            }

            double[] bounds = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                    Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            for (GalaxyData.StarData star : galaxy.stars()) {
                includeProjectedBounds(star.id(), bounds);
                includeBodyBounds(star.bodies(), bounds);
            }
            if (Double.isFinite(bounds[0]) && bounds[2] - bounds[0] < 2.0 && bounds[3] - bounds[1] < 2.0) {
                compactGalaxyCenters.put(galaxy.id(), new double[]{(bounds[0] + bounds[2]) * 0.5,
                        (bounds[1] + bounds[3]) * 0.5});
            }
        }
    }

    private void mapGalaxyBodies(List<CelestialBodyData> bodies, ResourceLocation galaxyId) {
        for (CelestialBodyData body : bodies) {
            galaxyByBody.put(body.id(), galaxyId);
            mapGalaxyBodies(body.bodies(), galaxyId);
        }
    }

    private void includeBodyBounds(List<CelestialBodyData> bodies, double[] bounds) {
        for (CelestialBodyData body : bodies) {
            includeProjectedBounds(body.id(), bounds);
            includeBodyBounds(body.bodies(), bounds);
        }
    }

    private void includeProjectedBounds(ResourceLocation id, double[] bounds) {
        double[] screen = projectedNode(id);
        if (screen[2] > 0.05 && Double.isFinite(screen[0]) && Double.isFinite(screen[1])) {
            bounds[0] = Math.min(bounds[0], screen[0]);
            bounds[1] = Math.min(bounds[1], screen[1]);
            bounds[2] = Math.max(bounds[2], screen[0]);
            bounds[3] = Math.max(bounds[3], screen[1]);
        }
    }

    private double[] projectedNode(ResourceLocation id) {
        Node node = byId.get(id);
        return node == null ? new double[]{Double.NaN, Double.NaN, Double.NaN} : project(node.pos());
    }

    private void drawCompactGalaxyLabels(GuiGraphics g) {
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            double[] center = compactGalaxyCenters.get(galaxy.id());
            if (center == null || center[0] < -20 || center[0] > width + 20
                    || center[1] < -20 || center[1] > height + 20) continue;
            g.drawString(font, galaxy.name(), (int) center[0] + 6, (int) center[1] - 4, TEXT, false);
        }
    }

    private void drawOrbits(GuiGraphics g, Node focused, boolean overlay) {
        g.flush();
        Matrix4f m = g.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        boolean any = false;
        for (Node node : nodes) {
            if (node.orbit() == null || node.parent() == null || node.orbit().period() <= 0.0 || node.body() == null) {
                continue;
            }
            Node parent = byId.get(node.parent());
            if (parent == null) continue;
            boolean strong = node == focused || parent == focused;
            int alpha = strong ? 190 : 70;
            int rgb = node.kind().equals("moon") ? 0x9AA8C0 : 0x6F93D6;
            double px = node.orbit().distance() * moonScale.getOrDefault(node.id(), 1.0) * ppu;
            double fade = Math.max(0.0, Math.min(1.0, 1.0 - (px - 0.9 * height) / (0.9 * height)));
            alpha = (int) Math.round(alpha * fade);
            if (alpha < 3) continue;
            double[] prev = null;
            for (int k = 0; k <= PATH_SEGMENTS; k++) {
                double t = node.orbit().period() * k / PATH_SEGMENTS;
                double[] p = project(parent.pos().add(node.body().positionAt(t).scale(moonScale.getOrDefault(node.id(), 1.0))));
                if (prev != null && overlay && !insideBody((p[0] + prev[0]) * 0.5, (p[1] + prev[1]) * 0.5)) {
                    prev = p;
                    continue;
                }
                if (prev != null && Math.abs(p[0] - prev[0]) < 6000 && Math.abs(p[1] - prev[1]) < 6000) {
                    double dx = p[0] - prev[0];
                    double dy = p[1] - prev[1];
                    double len = Math.hypot(dx, dy);
                    if (len > 1.0e-3) {
                        double w = (strong ? 0.8 : 0.55) / len;
                        float ox = (float) (-dy * w);
                        float oy = (float) (dx * w);
                        double towardCamera = (cameraDistance - p[2]) * ppu / (0.8 * height);
                        int a = (int) Math.round(alpha * (0.45 + 0.55
                                * Math.max(0.0, Math.min(1.0, 0.5 + towardCamera))));
                        a = Math.max(0, Math.min(255, overlay ? (int) (a * 0.6) : a));
                        buf.addVertex(m, (float) prev[0] - ox, (float) prev[1] - oy, 0f).setColor((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, a);
                        buf.addVertex(m, (float) prev[0] + ox, (float) prev[1] + oy, 0f).setColor((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, a);
                        buf.addVertex(m, (float) p[0] + ox, (float) p[1] + oy, 0f).setColor((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, a);
                        buf.addVertex(m, (float) p[0] - ox, (float) p[1] - oy, 0f).setColor((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, a);
                        any = true;
                    }
                }
                prev = p;
            }
        }
        if (any) {
            MeshData mesh = buf.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
        RenderSystem.disableBlend();
    }

    private double displayRadius(Node node) {
        double[] screen = project(node.pos());
        if (screen[2] <= 0.05) return 0.0;
        return node.radius() * focalLength / screen[2];
    }

    private boolean insideBody(double x, double y) {
        for (double[] hit : hits) {
            if (Math.hypot(hit[1] - x, hit[2] - y) <= hit[3]) return true;
        }
        return false;
    }

    private void drawNodeMarker(GuiGraphics g, int index, Node node, Node focused) {
        double[] s = project(node.pos());
        if (s[2] <= 0.05 || !Double.isFinite(s[0]) || !Double.isFinite(s[1])) return;
        double r = displayRadius(node);
        double hitRadius = Math.max(6.0, r);
        hits.add(new double[]{index, s[0], s[1], hitRadius});
        if (s[0] < -20 || s[0] > width + 20 || s[1] < -20 || s[1] > height + 20) return;
        if (node.id().equals(here)) circle(g, s[0], s[1], r + 6.0, HERE);
    }

    private void renderCelestialScene(GuiGraphics graphics, List<Integer> order, Node focused, double worldTimeDays) {
        graphics.flush();
        Matrix4f rotation = new Matrix4f().rotationX((float) pitch).rotateY((float) yaw);
        Matrix4f view = new Matrix4f(rotation);
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(75.0),
                (float) width / height, 0.05f, (float) Math.min(farPlane, Float.MAX_VALUE / 4.0));
        GameRenderer gameRenderer = Minecraft.getInstance().gameRenderer;
        Matrix4f originalProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        Vector3f cameraOffset = new Matrix4f(rotation).invert()
                .transformDirection(new Vector3f(0.0f, 0.0f, (float) cameraDistance));
        SpaceVec3 observerSpace = new SpaceVec3(focused.pos().x() + cameraOffset.x,
                focused.pos().y() + cameraOffset.y, focused.pos().z() + cameraOffset.z);
        Vector3f cameraForward = new Matrix4f(rotation).invert()
                .transformDirection(new Vector3f(0.0f, 0.0f, -1.0f)).normalize();

        CameraMatrices cameraMatrices = VeilRenderSystem.renderer().getCameraMatrices();
        CameraMatrices savedCameraMatrices = new CameraMatrices();
        cameraMatrices.backup(savedCameraMatrices);
        gameRenderer.resetProjectionMatrix(projection);
        cameraMatrices.update(projection, view, 0.0, 0.0, 0.0);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        NavigationCelestialRenderer.beginFrame(view, projection,
                (float) (focalLength * Minecraft.getInstance().getWindow().getGuiScale()));

        boolean wasDepthEnabled = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean oldDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        try (ByteBufferBuilder builder = new ByteBufferBuilder(1024)) {
            MultiBufferSource.BufferSource buffers = MultiBufferSource.immediate(builder);
            List<SpaceVec3> suns = nodes.stream().filter(Node::star).map(Node::pos).toList();
            for (Node node : nodes) {
                if (node.starData() != null) NavigationCelestialRenderer.registerStar(node.starData(), node.pos());
                else NavigationCelestialRenderer.registerBody(node.body(), node.pos());
            }
            for (int index : order) {
                Node node = nodes.get(index);
                double depth = project(node.pos())[2];
                if (depth <= 0.05 || depth >= farPlane) continue;
                PoseStack poseStack = new PoseStack();
                if (node.starData() != null) {
                    NavigationCelestialRenderer.renderStar(poseStack, buffers, node.starData(), node.pos(),
                            observerSpace, suns, cameraForward, (float) worldTimeDays * 1200.0f);
                } else {
                    NavigationCelestialRenderer.renderBody(poseStack, buffers, node.body(), node.pos(),
                            observerSpace, suns, worldTimeDays);
                }
            }
            buffers.endBatch();
        } finally {
            gameRenderer.resetProjectionMatrix(originalProjection);
            cameraMatrices.restore(savedCameraMatrices);
            RenderSystem.depthMask(true);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.depthMask(oldDepthMask);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            if (!wasDepthEnabled) RenderSystem.disableDepthTest();
        }
    }

    private void drawLabel(GuiGraphics g, int index, Node node, Node focused) {
        ResourceLocation galaxyId = galaxyByBody.get(node.id());
        if (galaxyId != null && compactGalaxyCenters.containsKey(galaxyId)) return;
        double[] s = project(node.pos());
        if (s[2] <= 0.05 || !Double.isFinite(s[0]) || !Double.isFinite(s[1])) return;
        double r = displayRadius(node);
        if (s[0] < -20 || s[0] > width + 20 || s[1] < -20 || s[1] > height + 20) return;
        boolean label = node == focused || node.star() || node.id().equals(here);
        if (!label) {
            Node parent = byId.get(node.parent());
            if (parent == null) {
                label = true;
            } else {
                double[] ps = project(parent.pos());
                label = Math.hypot(s[0] - ps[0], s[1] - ps[1]) > 34.0;
            }
        }
        if (!label) return;
        g.drawString(font, node.name(), (int) (s[0] + r + 6), (int) s[1] - 4,
                node == focused ? 0xFFFFFFFF : TEXT, false);
    }

    private void drawInfo(GuiGraphics g, Node node) {
        int x = 14;
        int y = 12;
        g.drawString(font, node.name(), x, y, 0xFFFFFFFF, false);
        g.drawString(font, node.id().toString(), x, y + 11, DIM, false);
        g.drawString(font, Component.translatable("gui.astronautics.navigation.kind." + node.kind()), x, y + 22, DIM, false);
        g.drawString(font, Component.translatable("gui.astronautics.navigation.radius",
                String.format("%,.0f", node.radius())), x, y + 33, DIM, false);
        if (node.orbit() != null) {
            g.drawString(font, Component.translatable("gui.astronautics.navigation.orbit",
                    String.format("%,.0f", node.orbit().distance())), x, y + 44, DIM, false);
            g.drawString(font, Component.translatable("gui.astronautics.navigation.period",
                    String.format("%,.1f", node.orbit().period())), x, y + 55, DIM, false);
        }
        if (node.id().equals(here)) {
            g.drawString(font, Component.translatable("gui.astronautics.navigation.you_are_here"), x, y + 66, HERE, false);
        }
    }

    private static void circle(GuiGraphics g, double cx, double cy, double r, int color) {
        int steps = (int) Math.max(24, Math.min(400, r * 5));
        for (int i = 0; i < steps; i++) {
            double a = i * Math.PI * 2.0 / steps;
            int x = (int) Math.round(cx + Math.cos(a) * r);
            int y = (int) Math.round(cy + Math.sin(a) * r);
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    // ----------------------------------------------------------------- input

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        ppu = Math.max(1.0e-9, Math.min(1.0e3, ppu * (scrollY > 0 ? 1.2 : 1.0 / 1.2)));
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 || button == 1) {
            yaw += dragX * 0.008;
            pitch = Math.max(-1.5, Math.min(1.5, pitch + dragY * 0.008));
            dragTotal += Math.abs(dragX) + Math.abs(dragY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        dragTotal = 0.0;
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && dragTotal < 4.0) {
            int best = -1;
            double bestDistance = Double.MAX_VALUE;
            for (double[] hit : hits) {
                double d = Math.hypot(hit[1] - mouseX, hit[2] - mouseY);
                if (d <= Math.max(10.0, hit[3]) && d < bestDistance) {
                    best = (int) hit[0];
                    bestDistance = d;
                }
            }
            if (best >= 0) setFocus(best);
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_TAB) {
            setFocus(focus + 1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT) {
            setFocus(focus - 1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_HOME) {
            focusOnHere();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
