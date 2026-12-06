package com.encdata.astronautics.client;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.api.celestial.CelestialEnvironment;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialPositionResolver;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceVec3;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class CelestialObserver {
    private CelestialObserver() {}

    static SpaceVec3 spacePosition(Entity observer, Camera camera, Quaternionf skyOrientation, float partialTick) {
        Vec3 renderPosition = observer.getPosition(partialTick);
        SpaceVec3 observerPosition = renderPosition(observer, skyOrientation, renderPosition);
        Vec3 cameraOffset = camera.getPosition().subtract(renderPosition);
        return observerPosition.add(new SpaceVec3(cameraOffset.x, cameraOffset.y, cameraOffset.z));
    }

    static SpaceVec3 universePosition(Entity observer, float partialTick) {
        if (!SpaceConstants.isSpace(observer.level())) {
            return renderPosition(observer, skyOrientation(observer), observer.getPosition(partialTick));
        }
        SpaceVec3 position = bodyPosition(observer);
        SpaceGridAddress grid;
        if (SpaceGridClientState.received()) {
            grid = SpaceGridClientState.address();
        } else {
            grid = SpaceGridAddress.ORIGIN;
        }
        return SpacePosition.normalize(grid, position.x(), position.y(), position.z()).originFrame();
    }

    static SpacePosition navigationPosition(Entity observer, float partialTick) {
        Vec3 position = observer.getPosition(partialTick);
        if (SpaceConstants.isSpace(observer.level())) {
            SpaceGridAddress grid = SpaceGridClientState.received()
                    ? SpaceGridClientState.address() : SpaceGridAddress.ORIGIN;
            return SpacePosition.normalize(grid, position.x, position.y, position.z);
        }

        var bodyData = SpaceCatalog.bodyForDimension(observer.level().dimension()).orElse(null);
        if (bodyData == null) {
            return SpacePosition.normalize(SpaceGridAddress.ORIGIN, position.x, position.y, position.z);
        }
        CelestialEnvironment environment = environment(bodyData);

        SpacePosition bodyPosition = CelestialPositionResolver.resolvePosition(bodyData.id(),
                SpaceCatalog.galaxies().values(), timeDays(observer.level()));
        if (bodyPosition == null) {
            return SpacePosition.normalize(SpaceGridAddress.ORIGIN, position.x, position.y, position.z);
        }

        double altitude = Math.max(0.0, position.y);
        int visibilityStart = AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
        if (environment.customSkybox()) {
            if (altitude < visibilityStart) return bodyPosition;
            int spaceAltitude = AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks();
            double progress = visibilityStart >= spaceAltitude ? 1.0
                    : Math.clamp((altitude - visibilityStart) / (spaceAltitude - visibilityStart), 0.0, 1.0);
            Vector3f ascentOffset = new Vector3f(0.0f,
                    (float) (bodyData.radius() + AstronauticsServerConfig.INSTANCE.planetExitClearance.get() * progress), 0.0f);
            skyOrientation(observer).transformInverse(ascentOffset);
            return bodyPosition.add(new SpaceVec3(ascentOffset.x, ascentOffset.y, ascentOffset.z));
        }
        return bodyPosition.add(new SpaceVec3(position.x, position.y, position.z));
    }

    static SpaceVec3 universePosition(Entity observer) {
        return universePosition(observer, 1.0f);
    }

    static SpaceVec3 bodyPosition(Entity observer) {
        return bodyPosition(observer, observer.position(), SpaceFlightPhysics.logicalAltitude(observer));
    }

    static double renderAltitude(Entity observer, float partialTick) {
        return Math.max(0.0, observer.getPosition(partialTick).y);
    }

    private static SpaceVec3 bodyPosition(Entity observer, Vec3 renderPosition, double altitude) {
        if (SpaceConstants.isSpace(observer.level())) {
            return new SpaceVec3(renderPosition.x, renderPosition.y, renderPosition.z);
        }

        var bodyData = SpaceCatalog.bodyForDimension(observer.level().dimension()).orElse(null);
        if (bodyData != null) {
            CelestialEnvironment environment = environment(bodyData);
            double timeDays = timeDays(observer.level());
            SpaceVec3 planetPosition = CelestialGalaxyCache.bodyPosition(
                    bodyData.id(), timeDays);
            if (planetPosition != null) {
                if (environment.customSkybox()) {
                    if (altitude < AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks()) {
                        return planetPosition;
                    }
                }
                return planetPosition.add(new SpaceVec3(renderPosition.x, renderPosition.y, renderPosition.z));
            }
        }
        return new SpaceVec3(renderPosition.x, renderPosition.y, renderPosition.z);
    }

    static double timeDays(Level level) {
        return level.getDayTime() / 24000.0;
    }

    static Quaternionf skyOrientation(Entity observer) {
        var bodyData = SpaceCatalog.bodyForDimension(observer.level().dimension()).orElse(null);
        if (bodyData == null) return new Quaternionf();
        CelestialEnvironment environment = environment(bodyData);
        if (!environment.customSkybox()) return new Quaternionf();

        double timeDays = timeDays(observer.level());
        SpaceVec3 bodyPosition = null;
        SpaceVec3 sunPosition = null;
        for (CelestialGalaxyCache.ResolvedGalaxy resolved :
                CelestialGalaxyCache.resolve(timeDays)) {
            GalaxyData galaxy = resolved.galaxy();
            var positions = resolved.positions();
            SpaceVec3 foundBody = positions.get(bodyData.id());
            if (foundBody == null) continue;
            bodyPosition = foundBody;
            for (GalaxyData.StarData star : galaxy.stars()) {
                sunPosition = positions.get(star.id());
                if (sunPosition != null) break;
            }
            break;
        }
        if (bodyPosition == null || sunPosition == null) return new Quaternionf();

        SpaceVec3 sunVector = sunPosition.subtract(bodyPosition);
        Vector3f source = new Vector3f((float) sunVector.x(), (float) sunVector.y(), (float) sunVector.z());
        if (source.lengthSquared() < 1.0e-8f) return new Quaternionf();
        source.normalize();

        String axisName = environment.skyRotationAxis().toLowerCase(java.util.Locale.ROOT);
        Vector3f axis = switch (axisName) {
            case "x" -> new Vector3f(1.0f, 0.0f, 0.0f);
            case "y" -> new Vector3f(0.0f, 1.0f, 0.0f);
            default -> new Vector3f(0.0f, 0.0f, 1.0f);
        };

        Vector3f horizon = axis.z != 0.0f ? new Vector3f(1.0f, 0.0f, 0.0f)
                : new Vector3f(0.0f, 0.0f, 1.0f);

        float dayAngle = bodyData.visual().rotationAt(timeDays);

        Quaternionf faceSunAtHorizon = new Quaternionf().rotationTo(source, horizon);
        Quaternionf rotateDay = new Quaternionf().rotateAxis(dayAngle, axis.x, axis.y, axis.z);
        return rotateDay.mul(faceSunAtHorizon);
    }

    private static SpaceVec3 renderPosition(Entity observer, Quaternionf skyOrientation, Vec3 renderPosition) {
        var bodyData = SpaceCatalog.bodyForDimension(observer.level().dimension()).orElse(null);
        if (bodyData != null) {
            CelestialEnvironment environment = environment(bodyData);
            double altitude = Math.max(0.0, renderPosition.y);
            int visibilityStart = AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
            if (altitude >= visibilityStart) {
                int spaceAltitude = AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks();
                double progress = visibilityStart >= spaceAltitude ? 1.0
                        : Math.clamp((altitude - visibilityStart) / (spaceAltitude - visibilityStart), 0.0, 1.0);
                Vector3f ascentOffset = new Vector3f(0.0f,
                        (float) (bodyData.radius() + AstronauticsServerConfig.INSTANCE.planetExitClearance.get() * progress), 0.0f);
                if (environment.customSkybox()) {
                    skyOrientation.transformInverse(ascentOffset);
                }
                double timeDays = timeDays(observer.level());
                SpaceVec3 planetPosition = CelestialGalaxyCache.bodyPosition(bodyData.id(), timeDays);
                if (planetPosition != null) {
                    return planetPosition.add(new SpaceVec3(ascentOffset.x, ascentOffset.y, ascentOffset.z));
                }
            }
        }
        return bodyPosition(observer, renderPosition, Math.max(0.0, renderPosition.y));
    }

    private static CelestialEnvironment environment(CelestialBodyData body) {
        return AstronauticsCelestialApi.environment(body);
    }
}
