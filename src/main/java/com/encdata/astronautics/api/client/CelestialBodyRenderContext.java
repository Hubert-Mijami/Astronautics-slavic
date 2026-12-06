package com.encdata.astronautics.api.client;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.api.celestial.CelestialBodyType;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;

import java.util.List;
import java.util.Objects;

public record CelestialBodyRenderContext(
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        CelestialBodyData body,
        SpaceVec3 position,
        SpaceVec3 observerPosition,
        List<SpaceVec3> suns,
        double timeDays,
        double renderScale,
        RenderView renderView
) {
    public CelestialBodyRenderContext {
        Objects.requireNonNull(poseStack, "poseStack");
        Objects.requireNonNull(bufferSource, "bufferSource");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(observerPosition, "observerPosition");
        Objects.requireNonNull(renderView, "renderView");
        if (!Double.isFinite(timeDays) || !Double.isFinite(renderScale) || renderScale <= 0.0) {
            throw new IllegalArgumentException("celestial render time and scale must be finite and scale positive");
        }
        suns = List.copyOf(suns);
    }

    public enum RenderView {
        SKY,
        NAVIGATION
    }

    public <T> T typeData(CelestialBodyType<T> type) {
        return AstronauticsCelestialApi.decodeBodyTypeData(body, type);
    }
}
