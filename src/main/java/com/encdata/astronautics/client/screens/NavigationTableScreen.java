package com.encdata.astronautics.client.screens;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.client.NavigationCelestialRenderer;
import com.encdata.astronautics.client.sky.BackgroundStarRenderer;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialPositionResolver;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.OrbitData;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpacePosition;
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
import net.minecraft.client.gui.components.PlayerFaceRenderer;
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
public final class NavigationTableScreen extends Screen {
    private static final int PATH_SEGMENTS = 192;
    private static final double NAVIGATION_RENDER_RANGE = 1.0e12;
    private static final double TRANSITION_DISTANCE_THRESHOLD = 1.0e6;
    private static final double INSTANT_SELECTION_DISTANCE = 1.0e10;
    private static final long MIN_TRANSITION_DURATION_NANOS = 650_000_000L;
    private static final long MAX_TRANSITION_DURATION_NANOS = 1_500_000_000L;
    private static final int TEXT = 0xFFE8EDF7;
    private static final int DIM = 0xFF8D99B0;

    private static final class Node {
        private final ResourceLocation id;
        private final ResourceLocation parent;
        private final String name;
        private final String kind;
        private final String kindLabelKey;
        private final boolean star;
        private final double radius;
        private SpacePosition pos;
        private SpaceVec3 renderPos = SpaceVec3.ZERO;
        private double renderScale = 1.0;
        private final OrbitData orbit;
        private final CelestialBodyData body;
        private final GalaxyData.StarData starData;
        private final double orbitTimeDays;

        private Node(ResourceLocation id, ResourceLocation parent, String name, String kind, String kindLabelKey,
                     boolean star,
                     double radius, SpacePosition pos, OrbitData orbit, CelestialBodyData body,
                     GalaxyData.StarData starData, double orbitTimeDays) {
            this.id = id;
            this.parent = parent;
            this.name = name;
            this.kind = kind;
            this.kindLabelKey = kindLabelKey;
            this.star = star;
            this.radius = radius;
            this.pos = pos;
            this.orbit = orbit;
            this.body = body;
            this.starData = starData;
            this.orbitTimeDays = orbitTimeDays;
        }

        private ResourceLocation id() { return id; }
        private ResourceLocation parent() { return parent; }
        private String name() { return name; }
        private String kind() { return kind; }
        private String kindLabelKey() { return kindLabelKey; }
        private boolean star() { return star; }
        private double radius() { return radius; }
        private SpacePosition pos() { return pos; }
        private SpaceVec3 renderPos() { return renderPos; }
        private double renderScale() { return renderScale; }
        private OrbitData orbit() { return orbit; }
        private CelestialBodyData body() { return body; }
        private GalaxyData.StarData starData() { return starData; }
        private double orbitTimeDays() { return orbitTimeDays; }
    }
    private record LabelHit(double left, double top, double right, double bottom,
                            int nodeIndex, ResourceLocation galaxyId) {}

    private final List<Node> nodes = new ArrayList<>();
    private final Map<ResourceLocation, Node> byId = new HashMap<>();
    private final Map<ResourceLocation, ResourceLocation> galaxyByBody = new HashMap<>();
    private final Map<ResourceLocation, double[]> compactGalaxyCenters = new HashMap<>();
    private final Map<ResourceLocation, SpacePosition> compactGalaxyPositions = new HashMap<>();
    private final List<double[]> hits = new ArrayList<>();
    private final List<LabelHit> labelHits = new ArrayList<>();
    private final Map<ResourceLocation, Double> moonScale = new HashMap<>();
    private static ResourceLocation savedFocus;
    private static boolean savedView;
    private static double savedYaw;
    private static double savedPitch;
    private static double savedPpu;
    private static double savedPanX;
    private static double savedPanY;
    private static double savedPanZ;
    private static SpacePosition savedCameraCenterOverride;
    private int focus;
    private double yaw = 0.6;
    private double pitch = 0.45;
    private double ppu = 1.0e-3;
    private double panX;
    private double panY;
    private double panZ;
    private SpacePosition cameraCenterOverride;
    private SpacePosition cameraTransitionFrom;
    private long cameraTransitionStart;
    private long cameraTransitionDuration = MIN_TRANSITION_DURATION_NANOS;
    private double cameraDistance = 1.0;
    private double farPlane = 100.0;
    private double focalLength;
    private SpacePosition projectionOrigin;
    private double dragTotal;
    private double playerMarkerX;
    private double playerMarkerY;
    private boolean playerMarkerVisible;
    private boolean showPlanetInfo = true;
    private long collectedCatalogRevision = Long.MIN_VALUE;
    private ResourceLocation here;
    private int cx;
    private int cy;

    private NavigationTableScreen() {
        super(Component.translatable("block.astronautics.navigation_table"));
    }

    public static void open() {
        Minecraft.getInstance().setScreen(new NavigationTableScreen());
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
                panX = savedPanX;
                panY = savedPanY;
                panZ = savedPanZ;
                cameraCenterOverride = savedCameraCenterOverride;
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
            savedPanX = panX;
            savedPanY = panY;
            savedPanZ = panZ;
            savedCameraCenterOverride = cameraCenterOverride;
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
            SpacePosition galaxyPosition = SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                    galaxy.position().x(), galaxy.position().y(), galaxy.position().z());
            double scaledDays = days * galaxy.timeScale();
            for (GalaxyData.StarData star : galaxy.stars()) {
                SpacePosition pos = galaxyPosition.add(star.position());
                add(new Node(star.id(), null, star.name(), "star", "gui.astronautics.navigation.kind.star",
                        true, star.radius(), pos, null, null,
                        star, scaledDays));
                addBodies(star.bodies(), star.id(), true, pos, scaledDays);
            }
        }
        collectedCatalogRevision = SpaceCatalog.revision();
    }

    private void addBodies(List<CelestialBodyData> bodies, ResourceLocation parent, boolean parentIsStar,
                           SpacePosition parentPosition, double timeDays) {
        for (CelestialBodyData body : bodies) {
            SpaceVec3 displacement = body.positionAt(timeDays);
            SpacePosition pos = parentPosition.add(displacement);
            OrbitData orbitPreview = AstronauticsCelestialApi.orbitPreview(body).orElse(null);
            if (!parentIsStar && orbitPreview != null && byId.get(parent) != null) {
                double k = moonFactor(byId.get(parent), orbitPreview);
                moonScale.put(body.id(), k);
                pos = parentPosition.add(displacement.scale(k));
            }
            String defaultKind = parentIsStar ? "planet" : "moon";
            add(new Node(body.id(), parent, body.name(), defaultKind,
                    AstronauticsCelestialApi.navigationLabelKey(body, defaultKind), false,
                    body.radius(), pos, orbitPreview, body, null, timeDays));
            addBodies(body.bodies(), body.id(), false, pos, timeDays);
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
        int oldSize = nodes.size();
        int keep = focus;
        collect(days);
        focus = Math.min(keep, Math.max(0, nodes.size() - 1));
        if (oldSize != nodes.size()) focus = 0;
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
        panX = panY = panZ = 0.0;
        cameraCenterOverride = null;
        cameraTransitionFrom = null;
        showPlanetInfo = true;
    }

    private void selectFocus(int index) {
        if (nodes.isEmpty()) return;
        SpacePosition currentCenter = currentViewCenter();
        focus = Math.floorMod(index, nodes.size());
        panX = panY = panZ = 0.0;
        cameraCenterOverride = null;
        SpaceVec3 distanceOffset = currentCenter.renderOffsetFrom(nodes.get(focus).pos(),
                NAVIGATION_RENDER_RANGE).vector();
        double distance = Math.hypot(Math.hypot(distanceOffset.x(), distanceOffset.y()), distanceOffset.z());
        if (distance > INSTANT_SELECTION_DISTANCE) {
            cameraTransitionFrom = null;
            showPlanetInfo = true;
            return;
        }
        cameraTransitionFrom = currentCenter;
        cameraTransitionStart = System.nanoTime();
        double distanceSteps = Math.log10(Math.max(1.0, distance / TRANSITION_DISTANCE_THRESHOLD));
        cameraTransitionDuration = Math.min(MAX_TRANSITION_DURATION_NANOS,
                MIN_TRANSITION_DURATION_NANOS + (long) (100_000_000L * distanceSteps));
        showPlanetInfo = true;
    }

    private SpacePosition currentViewCenter() {
        SpacePosition target = nodes.get(focus).pos();
        if (cameraTransitionFrom == null) {
            return cameraCenterOverride == null
                    ? target.add(new SpaceVec3(panX, panY, panZ))
                    : cameraCenterOverride;
        }
        double progress = Math.min(1.0,
                (double) (System.nanoTime() - cameraTransitionStart) / cameraTransitionDuration);
        if (progress >= 1.0) {
            cameraTransitionFrom = null;
            return target;
        }
        double eased = progress * progress * (3.0 - 2.0 * progress);
        SpaceVec3 startOffset = cameraTransitionFrom.renderOffsetFrom(target, NAVIGATION_RENDER_RANGE).vector();
        return target.add(startOffset.scale(1.0 - eased));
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

    private double minimumCameraDistance(Node node) {
        return node.radius() + Math.max(0.2, node.radius() * 1.0e-4);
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

    private double[] project(Node node) {
        return project(node.renderPos());
    }

    private double[] project(SpaceVec3 p) {
        double[] r = rot(p.x(), p.y(), p.z());
        double depth = cameraDistance - r[2];
        if (depth <= 0.05) return new double[]{Double.NaN, Double.NaN, depth};
        double scale = focalLength / depth;
        return new double[]{cx + r[0] * scale, cy - r[1] * scale, depth};
    }

    private void updateRenderPositions(SpacePosition origin) {
        projectionOrigin = origin;
        for (Node node : nodes) {
            SpacePosition.RenderOffset offset = node.pos().renderOffsetFrom(origin, NAVIGATION_RENDER_RANGE);
            node.renderPos = offset.vector();
            node.renderScale = offset.scale();
        }
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (nodes.isEmpty() && collectedCatalogRevision != SpaceCatalog.revision()) {
            collect(worldTimeDays());
            if (!nodes.isEmpty()) {
                focusOnHere();
                fitView();
            }
        }
        if (nodes.isEmpty()) {
            renderBackground(g, mouseX, mouseY, partialTick);
            g.drawCenteredString(font, Component.translatable("gui.astronautics.navigation.empty"),
                    width / 2, height / 2, DIM);
            return;
        }
        double currentWorldDays = worldTimeDays();
        refreshPositions(currentWorldDays);
        Node focused = nodes.get(focus);
        SpacePosition viewCenter = currentViewCenter();
        updateRenderPositions(viewCenter);
        focalLength = height * 0.5 / Math.tan(Math.toRadians(75.0) * 0.5);
        cameraDistance = Math.max(minimumCameraDistance(focused) * focused.renderScale(),
                focalLength / Math.max(ppu, 1.0e-9));
        ppu = focalLength / cameraDistance;
        updateGalaxyLod();
        double maxRange = 0.0;
        for (Node node : nodes) {
            SpaceVec3 relative = node.renderPos();
            maxRange = Math.max(maxRange, Math.sqrt(relative.x() * relative.x()
                    + relative.y() * relative.y() + relative.z() * relative.z())
                    + node.radius() * node.renderScale());
        }
        farPlane = Math.max(cameraDistance * 2.0, cameraDistance + maxRange * 2.0 + 1.0);
        renderBackground(g, mouseX, mouseY, partialTick);
        hits.clear();
        labelHits.clear();

        drawOrbits(g, focused, false);

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) order.add(i);
        order.sort(Comparator.comparingDouble(i -> project(nodes.get(i))[2]));
        renderCelestialScene(g, order, currentWorldDays);
        for (int i : order) drawNodeMarker(g, i, nodes.get(i), focused);
        drawOrbits(g, focused, true);

        for (int i : order) drawLabel(g, i, nodes.get(i), focused);
        drawCompactGalaxyLabels(g, focused);
        drawPlayerMarker(g, partialTick);
        if (showPlanetInfo) drawInfo(g, focused);
    }

    private void updateGalaxyLod() {
        galaxyByBody.clear();
        compactGalaxyCenters.clear();
        compactGalaxyPositions.clear();
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                galaxyByBody.put(star.id(), galaxy.id());
                mapGalaxyBodies(star.bodies(), galaxy.id());
            }

            double[] bounds = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                    Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            boolean everyObjectSubPixel = true;
            for (GalaxyData.StarData star : galaxy.stars()) {
                everyObjectSubPixel &= includeProjectedBounds(star.id(), bounds);
                everyObjectSubPixel &= includeBodyBounds(star.bodies(), bounds);
            }
            if (everyObjectSubPixel && Double.isFinite(bounds[0])
                    && bounds[2] - bounds[0] < 2.0 && bounds[3] - bounds[1] < 2.0) {
                compactGalaxyCenters.put(galaxy.id(), new double[]{(bounds[0] + bounds[2]) * 0.5,
                        (bounds[1] + bounds[3]) * 0.5});
                compactGalaxyPositions.put(galaxy.id(), SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                        galaxy.position().x(), galaxy.position().y(), galaxy.position().z()));
            }
        }
    }

    private void mapGalaxyBodies(List<CelestialBodyData> bodies, ResourceLocation galaxyId) {
        for (CelestialBodyData body : bodies) {
            galaxyByBody.put(body.id(), galaxyId);
            mapGalaxyBodies(body.bodies(), galaxyId);
        }
    }

    private boolean includeBodyBounds(List<CelestialBodyData> bodies, double[] bounds) {
        boolean everyObjectSubPixel = true;
        for (CelestialBodyData body : bodies) {
            everyObjectSubPixel &= includeProjectedBounds(body.id(), bounds);
            everyObjectSubPixel &= includeBodyBounds(body.bodies(), bounds);
        }
        return everyObjectSubPixel;
    }

    private boolean includeProjectedBounds(ResourceLocation id, double[] bounds) {
        Node node = byId.get(id);
        if (node == null) return true;
        double[] screen = project(node);
        if (screen[2] <= 0.05 || !Double.isFinite(screen[0]) || !Double.isFinite(screen[1])) return true;

        double radius = node.radius() * node.renderScale() * focalLength / screen[2];
        if (screen[0] + radius < 0.0 || screen[0] - radius > width
                || screen[1] + radius < 0.0 || screen[1] - radius > height) return true;
        bounds[0] = Math.min(bounds[0], screen[0] - radius);
        bounds[1] = Math.min(bounds[1], screen[1] - radius);
        bounds[2] = Math.max(bounds[2], screen[0] + radius);
        bounds[3] = Math.max(bounds[3], screen[1] + radius);
        return radius * 2.0 < 2.0;
    }

    private void drawCompactGalaxyLabels(GuiGraphics g, Node focused) {
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            double[] center = compactGalaxyCenters.get(galaxy.id());
            if (center == null || center[0] < -20 || center[0] > width + 20
                    || center[1] < -20 || center[1] > height + 20) continue;
            int x = (int) center[0] + 6;
            int y = (int) center[1] - 4;
            if (galaxy.id().equals(galaxyByBody.get(focused.id()))) {
                double[] selected = project(focused);
                if (selected[2] > 0.05 && Double.isFinite(selected[0]) && Double.isFinite(selected[1])) {
                    x = Math.max(x, (int) (selected[0] + displayRadius(focused) + 6));
                    y = Math.max(y, (int) selected[1] - 4 + font.lineHeight + 2);
                }
            }
            g.drawString(font, galaxy.name(), x, y, TEXT, false);
            labelHits.add(new LabelHit(x - 2, y - 2, x + font.width(galaxy.name()) + 2,
                    y + font.lineHeight + 2, -1, galaxy.id()));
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
            double px = node.orbit().distance() * moonScale.getOrDefault(node.id(), 1.0)
                    * parent.renderScale() * ppu;
            double fade = Math.max(0.0, Math.min(1.0, 1.0 - (px - 0.9 * height) / (0.9 * height)));
            alpha = (int) Math.round(alpha * fade);
            if (alpha < 3) continue;
            double[] prev = null;
            for (int k = 0; k <= PATH_SEGMENTS; k++) {
                double t = node.orbitTimeDays() + node.orbit().period() * k / PATH_SEGMENTS;
                SpaceVec3 orbitPosition = parent.renderPos().add(node.body().positionAt(t)
                        .scale(moonScale.getOrDefault(node.id(), 1.0) * parent.renderScale()));
                double[] p = project(orbitPosition);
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
        double[] screen = project(node);
        if (screen[2] <= 0.05) return 0.0;
        return node.radius() * node.renderScale() * focalLength / screen[2];
    }

    private boolean insideBody(double x, double y) {
        for (double[] hit : hits) {
            if (Math.hypot(hit[1] - x, hit[2] - y) <= hit[3]) return true;
        }
        return false;
    }

    private void drawNodeMarker(GuiGraphics g, int index, Node node, Node focused) {
        double[] s = project(node);
        if (s[2] <= 0.05 || !Double.isFinite(s[0]) || !Double.isFinite(s[1])) return;
        double r = displayRadius(node);
        double hitRadius = Math.max(6.0, r);
        hits.add(new double[]{index, s[0], s[1], hitRadius});
        if (s[0] < -20 || s[0] > width + 20 || s[1] < -20 || s[1] > height + 20) return;
    }

    private void drawPlayerMarker(GuiGraphics g, float partialTick) {
        playerMarkerVisible = false;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        SpacePosition playerPosition = NavigationCelestialRenderer.playerPosition(minecraft.player, partialTick);
        double[] screen = project(playerPosition.renderOffsetFrom(projectionOrigin,
                NAVIGATION_RENDER_RANGE).vector());
        if (screen[2] <= 0.05 || !Double.isFinite(screen[0]) || !Double.isFinite(screen[1])
                || screen[0] < -8 || screen[0] > width + 8 || screen[1] < -8 || screen[1] > height + 8) return;
        playerMarkerX = screen[0];
        playerMarkerY = screen[1];
        playerMarkerVisible = true;
        PlayerFaceRenderer.draw(g, minecraft.player.getSkin(), (int) Math.round(screen[0]) - 4,
                (int) Math.round(screen[1]) - 4, 8);
    }

    private void renderCelestialScene(GuiGraphics graphics, List<Integer> order, double worldTimeDays) {
        graphics.flush();
        Matrix4f rotation = new Matrix4f().rotationX((float) pitch).rotateY((float) yaw);
        Matrix4f view = new Matrix4f(rotation);
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(75.0),
                (float) width / height, 0.05f, (float) Math.min(farPlane, Float.MAX_VALUE / 4.0));
        GameRenderer gameRenderer = Minecraft.getInstance().gameRenderer;
        Matrix4f originalProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        Vector3f cameraOffset = new Matrix4f(rotation).invert()
                .transformDirection(new Vector3f(0.0f, 0.0f, (float) cameraDistance));
        SpaceVec3 observerSpace = new SpaceVec3(cameraOffset.x, cameraOffset.y, cameraOffset.z);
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
            List<SpaceVec3> suns = nodes.stream().filter(Node::star).map(Node::renderPos).toList();
            for (Node node : nodes) {
                if (node.starData() != null) {
                    NavigationCelestialRenderer.registerStar(node.starData(), node.renderPos(), node.renderScale());
                } else {
                    NavigationCelestialRenderer.registerBody(node.body(), node.renderPos(), node.renderScale());
                }
            }
            List<Integer> sceneOrder = new ArrayList<>(order);
            sceneOrder.sort(Comparator.comparingDouble((Integer index) -> project(nodes.get(index))[2])
                    .reversed());
            for (int index : sceneOrder) {
                Node node = nodes.get(index);
                double depth = project(node)[2];
                if (depth <= 0.05 || depth >= farPlane) continue;
                RenderSystem.depthMask(true);
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
                PoseStack poseStack = new PoseStack();
                if (node.starData() != null) {
                    NavigationCelestialRenderer.renderStar(poseStack, buffers, node.starData(), node.renderPos(),
                            observerSpace, suns, cameraForward, (float) worldTimeDays * 1200.0f,
                            node.renderScale());
                } else {
                    NavigationCelestialRenderer.renderBody(poseStack, buffers, node.body(), node.renderPos(),
                            observerSpace, suns, worldTimeDays, node.renderScale());
                }
                buffers.endBatch();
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
        if (node != focused && galaxyId != null && compactGalaxyCenters.containsKey(galaxyId)) return;
        double[] s = project(node);
        if (s[2] <= 0.05 || !Double.isFinite(s[0]) || !Double.isFinite(s[1])) return;
        double r = displayRadius(node);
        if (s[0] < -20 || s[0] > width + 20 || s[1] < -20 || s[1] > height + 20) return;
        boolean label = node == focused || node.star() || node.id().equals(here);
        if (!label) {
            Node parent = byId.get(node.parent());
            if (parent == null) {
                label = true;
            } else {
                double[] ps = project(parent);
                label = Math.hypot(s[0] - ps[0], s[1] - ps[1]) > 34.0;
            }
        }
        if (!label) return;
        int x = (int) (s[0] + r + 6);
        int y = (int) s[1] - 4;
        g.drawString(font, node.name(), x, y, node == focused ? 0xFFFFFFFF : TEXT, false);
        labelHits.add(new LabelHit(x - 2, y - 2, x + font.width(node.name()) + 2,
                y + font.lineHeight + 2, index, null));
    }

    private void drawInfo(GuiGraphics g, Node node) {
        int unit = font.lineHeight;
        int padding = Math.max(2, unit / 2);
        int gap = Math.max(2, unit / 3);
        Component kind = Component.translatable(node.kindLabelKey());
        int kindColor = switch (node.kind()) {
            case "star" -> 0xFFFFCA76;
            case "moon" -> 0xFFC5B4FF;
            default -> 0xFF8DD8FF;
        };
        int kindWidth = font.width(kind) + padding * 2;
        String radius = String.format("%,.0f", node.radius());
        String orbitDistance = node.orbit() == null ? "" : String.format("%,.0f", node.orbit().distance());
        String period = node.orbit() == null ? "" : String.format("%,.1f", node.orbit().period());
        boolean isHere = node.id().equals(here);
        int contentWidth = Math.max(font.width(node.name()) + kindWidth + gap,
                font.width(node.id().toString()));
        contentWidth = Math.max(contentWidth, infoRowWidth("gui.astronautics.navigation.label.radius", radius));
        if (node.orbit() != null) {
            contentWidth = Math.max(contentWidth,
                    infoRowWidth("gui.astronautics.navigation.label.orbit", orbitDistance));
            contentWidth = Math.max(contentWidth,
                    infoRowWidth("gui.astronautics.navigation.label.period", period));
        }
        if (isHere) contentWidth = Math.max(contentWidth,
                font.width(Component.translatable("gui.astronautics.navigation.you_are_here")));

        int screenMargin = Math.max(unit, Math.min(width, height) / 64);
        int availableWidth = Math.max(1, width - screenMargin * 2);
        int panelWidth = Math.min(availableWidth, Math.max(unit * 12, contentWidth + padding * 2));
        int x = screenMargin;
        int y = screenMargin;
        int badgeX = x + panelWidth - padding - kindWidth;
        int separatorY = y + unit * 3 + gap + 2;
        int rowY = separatorY + gap;
        int right = x + panelWidth;

        drawFittedString(g, Component.literal(node.name()), x + padding, y + 2,
                Math.max(1, badgeX - x - padding - gap), 0xFFFFFFFF);
        drawFittedString(g, kind, badgeX + padding, y + 2, kindWidth - padding * 2, kindColor);
        drawFittedString(g, Component.literal(node.id().toString()), x + padding,
                y + unit + 4, panelWidth - padding * 2, DIM);
        g.fill(x + padding, separatorY, right - padding, separatorY + 1, 0x66555555);

        drawInfoRow(g, "gui.astronautics.navigation.label.radius", radius,
                x + padding, right - padding, rowY);
        rowY += unit + gap;
        if (node.orbit() != null) {
            drawInfoRow(g, "gui.astronautics.navigation.label.orbit", orbitDistance,
                    x + padding, right - padding, rowY);
            rowY += unit + gap;
            drawInfoRow(g, "gui.astronautics.navigation.label.period", period,
                    x + padding, right - padding, rowY);
            rowY += unit + gap;
        }
        if (isHere) {
            g.drawString(font, Component.translatable("gui.astronautics.navigation.you_are_here"),
                    x + padding, rowY, 0xFF55AA55, false);
        }
    }

    private int infoRowWidth(String labelKey, String value) {
        return font.width(Component.translatable(labelKey)) + font.width(value) + font.lineHeight / 2;
    }

    private void drawInfoRow(GuiGraphics g, String labelKey, String value, int left, int right, int y) {
        g.drawString(font, Component.translatable(labelKey), left, y, DIM, false);
        g.drawString(font, value, right - font.width(value), y, TEXT, false);
    }

    private void drawFittedString(GuiGraphics g, Component text, int x, int y, int maxWidth, int color) {
        int textWidth = font.width(text);
        maxWidth = Math.max(1, maxWidth);
        if (textWidth <= maxWidth) {
            g.drawString(font, text, x, y, color, false);
            return;
        }
        float scale = (float) maxWidth / textWidth;
        g.pose().pushPose();
        g.pose().translate(x, y, 0.0);
        g.pose().scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    // ----------------------------------------------------------------- input

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        ppu = Math.max(1.0e-9, Math.min(1.0e3, ppu * (scrollY > 0 ? 1.2 : 1.0 / 1.2)));
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0) {
            SpacePosition currentCenter = currentViewCenter();
            cameraTransitionFrom = null;
            double scale = cameraDistance / focalLength;
            double dx = -dragX * scale;
            double dy = dragY * scale;
            double cyaw = Math.cos(yaw);
            double syaw = Math.sin(yaw);
            double cp = Math.cos(pitch);
            double sp = Math.sin(pitch);
            cameraCenterOverride = currentCenter.add(new SpaceVec3(
                    dx * cyaw + dy * sp * syaw,
                    dy * cp,
                    dx * syaw - dy * sp * cyaw));
            panX = panY = panZ = 0.0;
            showPlanetInfo = false;
            dragTotal += Math.abs(dragX) + Math.abs(dragY);
            return true;
        }
        if (button == 1) {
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
            if (playerMarkerVisible && Math.hypot(playerMarkerX - mouseX, playerMarkerY - mouseY) <= 7.0) {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.player != null && !nodes.isEmpty()) {
                    SpacePosition playerPosition = NavigationCelestialRenderer.playerPosition(minecraft.player, 1.0f);
                    cameraCenterOverride = playerPosition;
                    panX = panY = panZ = 0.0;
                    cameraTransitionFrom = null;
                    showPlanetInfo = false;
                }
                return true;
            }
            for (int i = labelHits.size() - 1; i >= 0; i--) {
                LabelHit hit = labelHits.get(i);
                if (mouseX < hit.left() || mouseX > hit.right()
                        || mouseY < hit.top() || mouseY > hit.bottom()) continue;
                if (hit.galaxyId() != null) {
                    focusOnGalaxy(hit.galaxyId());
                } else {
                    selectFocus(hit.nodeIndex());
                }
                return true;
            }
            int best = -1;
            double bestDistance = Double.MAX_VALUE;
            for (double[] hit : hits) {
                double d = Math.hypot(hit[1] - mouseX, hit[2] - mouseY);
                if (d <= Math.max(10.0, hit[3]) && d < bestDistance) {
                    best = (int) hit[0];
                    bestDistance = d;
                }
            }
            if (best >= 0) selectFocus(best);
        }
        return true;
    }

    private void focusOnGalaxy(ResourceLocation galaxyId) {
        SpacePosition center = compactGalaxyPositions.get(galaxyId);
        if (center == null) return;
        int closest = -1;
        double closestDistance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (!node.star() || !galaxyId.equals(galaxyByBody.get(node.id()))) continue;
            SpaceVec3 offset = node.pos().renderOffsetFrom(center, NAVIGATION_RENDER_RANGE).vector();
            double dx = offset.x();
            double dy = offset.y();
            double dz = offset.z();
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < closestDistance) {
                closest = i;
                closestDistance = distance;
            }
        }
        if (closest >= 0) selectFocus(closest);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_RIGHT) return true;
        if (keyCode == GLFW.GLFW_KEY_TAB) {
            selectFocus(focus + 1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_HOME) {
            int hereIndex = 0;
            for (int i = 0; i < nodes.size(); i++) {
                if (nodes.get(i).id().equals(here)) hereIndex = i;
            }
            selectFocus(hereIndex);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
