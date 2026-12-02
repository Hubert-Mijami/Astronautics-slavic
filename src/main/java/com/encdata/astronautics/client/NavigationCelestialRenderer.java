package com.encdata.astronautics.client;

import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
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

    public static void registerStar(GalaxyData.StarData star, SpaceVec3 position) {
        CelestialLighting.registerStar(position, position, star, 1.0);
    }

    public static void registerBody(CelestialBodyData body, SpaceVec3 position) {
        CelestialLighting.registerOcculter(position, body.radius());
    }

    public static void renderStar(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                  GalaxyData.StarData star, SpaceVec3 position, SpaceVec3 observer,
                                  List<SpaceVec3> suns, Vector3f cameraForward, float timeSeconds) {
        CelestialAtmosphereRenderer.render(poseStack, buffers, position, star.radius(), star.visual(),
                observer, suns, 1.0);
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
                cameraForward, timeSeconds, transmission, 1.0);
    }

    public static void renderBody(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                  CelestialBodyData body, SpaceVec3 position, SpaceVec3 observer,
                                  List<SpaceVec3> suns, double timeDays) {
        var visual = body.visual();
        double radius = body.radius();
        CelestialFeatureRenderer.renderRings(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, false, 1.0);
        CelestialSurfaceRenderer.renderBodyPass(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, false, false, false);
        if (visual.emissiveTexture().isPresent()) {
            CelestialSurfaceRenderer.renderBodyPass(poseStack, buffers, position, radius, visual,
                    observer, suns, timeDays, true, false, true);
        }
        CelestialFeatureRenderer.renderCloudLayers(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, 1.0);
        CelestialFeatureRenderer.renderRings(poseStack, buffers, position, radius, visual,
                observer, suns, timeDays, true, 1.0);
        CelestialAtmosphereRenderer.render(poseStack, buffers, position, radius, visual,
                observer, suns, 1.0);
        if (visual.glow()) {
            CelestialSurfaceRenderer.renderBodyPass(poseStack, buffers, position, radius, visual,
                    observer, suns, timeDays, true, true, false);
        }
    }
}
