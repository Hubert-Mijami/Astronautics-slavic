package com.encdata.astronautics.space;

import com.encdata.astronautics.api.celestial.CelestialEnvironment;
import com.encdata.astronautics.api.ship.AstronauticsShipApi;
import com.encdata.astronautics.content.blocks.stabilizing_thruster.StabilizingThrusterSystem;
import com.encdata.astronautics.registry.AstronauticsForceGroups;
import dev.ryanhcode.sable.api.physics.force.ForceGroup;
import dev.ryanhcode.sable.api.physics.force.ForceGroups;
import dev.ryanhcode.sable.api.physics.force.QueuedForceGroup;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.server.level.ServerLevel;
import org.joml.Vector3d;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class SableSpacePhysicsBridge {
    private static final ThreadLocal<GravityScratch> GRAVITY_SCRATCH =
            ThreadLocal.withInitial(GravityScratch::new);

    private SableSpacePhysicsBridge() {}

    public static void register() {
        SableEventPlatform.INSTANCE.onPhysicsTick(SableSpacePhysicsBridge::onPrePhysicsTick);
    }

    private static void onPrePhysicsTick(SubLevelPhysicsSystem physics, double timeStep) {
        if (!(physics.getLevel() instanceof ServerLevel level)) return;

        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        boolean space = SpaceConstants.isSpace(level);
        boolean planet = SpaceCatalog.isPlanetDimension(level.dimension());
        double celestialTimeDays = (level.getDayTime() + physics.getPartialPhysicsTick()) / 24000.0;
        double gravityCorrection = 0.0;
        double stepRetention = 1.0;
        var gravitySources = space
                ? CelestialGravity.sourcesAtTime(celestialTimeDays)
                : List.<CelestialGravity.GravitySource>of();
        if (planet) {
            CelestialEnvironment environment = SpaceCatalog.environmentPropertiesForDimension(level.dimension());
            gravityCorrection = PlanetEnvironmentData.EARTH_GRAVITY - environment.gravity();
            double retainedVelocity = Math.clamp(environment.airDrag(), 0.0, 1.0);
            stepRetention = Math.pow(retainedVelocity, timeStep * 20.0);
        }

        for (ServerSubLevel subLevel : container.getAllSubLevels()) {
            var handle = physics.getPhysicsHandle(subLevel);
            boolean valid = handle.isValid();
            if (valid) AstronauticsShipApi.physicsTick(subLevel, handle, timeStep);
            if (valid) StabilizingThrusterSystem.apply(subLevel, handle, timeStep, celestialTimeDays);
            if (valid) CrewPushes.apply(subLevel);

            if (space) {
                clearForceGroup(subLevel, ForceGroups.BALLOON_LIFT.get());
                clearForceGroup(subLevel, ForceGroups.PROPULSION.get());
                if (valid) {
                    var pose = subLevel.logicalPose();
                    MassData massData = subLevel.getMassTracker();
                    double shipMassKpg = massData.getMass();
                    var centerOfMass = massData.getCenterOfMass();
                    var gravityGroup = subLevel.getOrCreateQueuedForceGroup(
                            AstronauticsForceGroups.CELESTIAL_GRAVITY.get());

                    if (centerOfMass != null && shipMassKpg > 0.0) {
                        GravityScratch scratch = GRAVITY_SCRATCH.get();
                        Vector3d worldCenter = pose.transformPosition(centerOfMass, scratch.worldCenter);
                        SpacePosition globalCenter = SpacePosition.normalize(
                                SpaceGrids.shipGrid(level, subLevel),
                                worldCenter.x, worldCenter.y, worldCenter.z);
                        Arrays.fill(scratch.worldGradient, 0.0);
                        scratch.worldAcceleration.zero();
                        for (CelestialGravity.GravitySource source : gravitySources) {
                            CelestialGravity.addField(globalCenter, source, scratch.worldAcceleration,
                                    scratch.worldGradient, scratch.gravityDelta);
                        }
                        scratch.worldAcceleration.mul(shipMassKpg * timeStep, scratch.worldImpulse);
                        Vector3d localImpulse = subLevel.isTrackingIndividualQueuedForces()
                                ? new Vector3d() : scratch.localImpulse;
                        pose.transformNormalInverse(scratch.worldImpulse, localImpulse);
                        gravityGroup.applyAndRecordPointForce(centerOfMass, localImpulse);

                        toLocalGradient(scratch.worldGradient, pose.orientation(), scratch);
                        gravityGradientTorque(massData, scratch).mul(timeStep);
                        gravityGroup.getForceTotal().applyAngularImpulse(scratch.torqueImpulse);
                    }
                    ReentrySystem.damageIfDescending(subLevel, handle);
                }
                continue;
            }
            if (!planet || !valid) continue;

            Vector3d velocity = handle.getLinearVelocity(new Vector3d());
            Vector3d angularVelocity = handle.getAngularVelocity(new Vector3d());
            Vector3d linearCorrection = new Vector3d(
                    velocity.x * (stepRetention - 1.0),
                    gravityCorrection * timeStep + velocity.y * (stepRetention - 1.0),
                    velocity.z * (stepRetention - 1.0));
            Vector3d angularCorrection = angularVelocity.mul(stepRetention - 1.0);
            handle.addLinearAndAngularVelocity(linearCorrection, angularCorrection);
            ReentrySystem.damageIfDescending(subLevel, handle);
        }
    }

    private static void clearForceGroup(ServerSubLevel subLevel, ForceGroup group) {
        Map<ForceGroup, QueuedForceGroup> groups = subLevel.getQueuedForceGroups();
        if (groups == null) return;
        QueuedForceGroup queued = groups.get(group);
        if (queued != null) queued.reset();
    }

    private static void toLocalGradient(double[] worldGradient,
                                        org.joml.Quaterniondc orientation,
                                        GravityScratch scratch) {
        for (int column = 0; column < 3; column++) {
            switch (column) {
                case 0 -> scratch.localAxis.set(1.0, 0.0, 0.0);
                case 1 -> scratch.localAxis.set(0.0, 1.0, 0.0);
                default -> scratch.localAxis.set(0.0, 0.0, 1.0);
            }
            orientation.transform(scratch.localAxis, scratch.worldAxis);
            scratch.worldResult.set(
                    worldGradient[0] * scratch.worldAxis.x + worldGradient[1] * scratch.worldAxis.y
                            + worldGradient[2] * scratch.worldAxis.z,
                    worldGradient[3] * scratch.worldAxis.x + worldGradient[4] * scratch.worldAxis.y
                            + worldGradient[5] * scratch.worldAxis.z,
                    worldGradient[6] * scratch.worldAxis.x + worldGradient[7] * scratch.worldAxis.y
                            + worldGradient[8] * scratch.worldAxis.z);
            orientation.transformInverse(scratch.worldResult, scratch.localResult);
            scratch.localGradient[column] = scratch.localResult.x;
            scratch.localGradient[3 + column] = scratch.localResult.y;
            scratch.localGradient[6 + column] = scratch.localResult.z;
        }
    }

    private static Vector3d gravityGradientTorque(MassData massData, GravityScratch scratch) {
        var inertiaTensor = massData.getInertiaTensor();
        double[] inertia = scratch.inertia;
        inertia[0] = inertiaTensor.m00();
        inertia[1] = inertiaTensor.m10();
        inertia[2] = inertiaTensor.m20();
        inertia[3] = inertiaTensor.m01();
        inertia[4] = inertiaTensor.m11();
        inertia[5] = inertiaTensor.m21();
        inertia[6] = inertiaTensor.m02();
        inertia[7] = inertiaTensor.m12();
        inertia[8] = inertiaTensor.m22();
        double halfTrace = (inertia[0] + inertia[4] + inertia[8]) * 0.5;
        double[] secondMoment = scratch.secondMoment;
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                int index = row * 3 + column;
                secondMoment[index] = (row == column ? halfTrace : 0.0) - inertia[index];
            }
        }

        double torqueX = 0.0;
        double torqueY = 0.0;
        double torqueZ = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            torqueX += secondMoment[3 + axis] * scratch.localGradient[6 + axis]
                    - secondMoment[6 + axis] * scratch.localGradient[3 + axis];
            torqueY += secondMoment[6 + axis] * scratch.localGradient[axis]
                    - secondMoment[axis] * scratch.localGradient[6 + axis];
            torqueZ += secondMoment[axis] * scratch.localGradient[3 + axis]
                    - secondMoment[3 + axis] * scratch.localGradient[axis];
        }
        return scratch.torqueImpulse.set(torqueX, torqueY, torqueZ);
    }

    private static final class GravityScratch {
        private final double[] worldGradient = new double[9];
        private final double[] localGradient = new double[9];
        private final double[] inertia = new double[9];
        private final double[] secondMoment = new double[9];
        private final Vector3d gravityDelta = new Vector3d();
        private final Vector3d worldCenter = new Vector3d();
        private final Vector3d worldAcceleration = new Vector3d();
        private final Vector3d worldImpulse = new Vector3d();
        private final Vector3d localImpulse = new Vector3d();
        private final Vector3d localAxis = new Vector3d();
        private final Vector3d worldAxis = new Vector3d();
        private final Vector3d worldResult = new Vector3d();
        private final Vector3d localResult = new Vector3d();
        private final Vector3d torqueImpulse = new Vector3d();
    }

}
