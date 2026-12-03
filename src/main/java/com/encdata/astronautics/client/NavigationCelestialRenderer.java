package com.encdata.astronautics.client;

import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.List;

public final class NavigationCelestialRenderer {
    private NavigationCelestialRenderer() {}

    public static void beginFrame(Matrix4fc view, Matrix4fc projection, float pixelsPerRadian) {
        CelestialLighting.clearFrame();
        CelestialBodyRenderer.VIEW_MATRIX.set(view);
        CelestialBodyRenderer.CLIP_MATRIX.set(projection).mul(view);
        CelestialBodyRenderer.PIXELS_PER_RADIAN = pixelsPerRadian;
    }

    public static SpacePosition playerPosition(Entity player, float partialTick) {
        return CelestialObserver.navigationPosition(player, partialTick);
    }

    public static void registerStar(GalaxyData.StarData star, SpaceVec3 position, double renderScale) {
        CelestialLighting.registerStar(position, position, star, renderScale);
    }

    public static void registerBody(CelestialBodyData body, SpaceVec3 position, double renderScale) {
        CelestialLighting.registerOcculter(position, body.radius() * renderScale);
    }

    public static void renderStar(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                  GalaxyData.StarData star, SpaceVec3 position, SpaceVec3 observer,
                                  List<SpaceVec3> suns, Vector3f cameraForward, float timeSeconds,
                                  double renderScale) {
        CelestialAtmosphereRenderer.render(poseStack, buffers, position, star.radius() * renderScale,
                star.visual(), observer, suns, renderScale);
        var player = Minecraft.getInstance().player;
        Vector3f direction = new Vector3f((float) (position.x() - observer.x()),
                (float) (position.y() - observer.y()), (float) (position.z() - observer.z()));
        Vector3f transmission = new Vector3f(1.0f);
        if (player != null && direction.lengthSquared() > 1.0e-8f) {
            Quaternionf skyOrientation = CelestialObserver.skyOrientation(player);
            skyOrientation.transform(direction).normalize();
            transmission = AtmosphericLightTransmission.transmittance(player, direction);
        }
        CelestialSunRenderer.render(poseStack, buffers, star, position, observer, false,
                cameraForward, timeSeconds, transmission, renderScale);
    }

    public static void renderBody(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                  CelestialBodyData body, SpaceVec3 position, SpaceVec3 observer,
                                  List<SpaceVec3> suns, double timeDays, double renderScale) {
        var visual = body.visual();
        double radius = body.radius() * renderScale;
        CelestialFeatureRenderer.renderRings(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, false, renderScale);
        CelestialSurfaceRenderer.renderBodyPass(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, false, false, false);
        if (visual.emissiveTexture().isPresent()) {
            CelestialSurfaceRenderer.renderBodyPass(poseStack, buffers, position, radius, visual,
                    observer, suns, timeDays, true, false, true);
        }
        CelestialFeatureRenderer.renderCloudLayers(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, renderScale);
        CelestialFeatureRenderer.renderRings(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, true, renderScale);
        if (visual.glow()) {
            CelestialSurfaceRenderer.renderBodyPass(poseStack, buffers, position, radius, visual,
                    observer, suns, timeDays, true, true, false);
        }
        buffers.endBatch();
        CelestialAtmosphereRenderer.render(poseStack, buffers, position, radius, visual,
                observer, suns, renderScale);
    }
}
