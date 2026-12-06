package com.encdata.astronautics.client;

import com.encdata.astronautics.space.CelestialGravity;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceShipIntegration;
import com.encdata.astronautics.space.SpaceVec3;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

final class NavigationTelemetry {
    record Attitude(Vec3 right, Vec3 up, Vec3 forward) {
        static Attitude fromNoseUp(Vec3 nose, Vec3 upHint) {
            Vec3 forward = nose.normalize();
            Vec3 right = forward.cross(upHint);
            if (right.length() < 1.0e-6) {
                right = forward.cross(new Vec3(1, 0, 0));
                if (right.length() < 1.0e-6) right = forward.cross(new Vec3(0, 0, 1));
            }
            right = right.normalize();
            return new Attitude(right, right.cross(forward).normalize(), forward);
        }

        static Attitude ofLook(double yawDegrees, double pitchDegrees) {
            double yaw = Math.toRadians(yawDegrees);
            double pitch = Math.toRadians(pitchDegrees);
            Vec3 forward = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
            Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
            return new Attitude(right, right.cross(forward), forward);
        }

        int headingDegrees() {
            double yaw = Math.toDegrees(Math.atan2(-forward.x, forward.z));
            return (int) Math.floorMod(Math.round(yaw + 180.0), 360L);
        }
    }

    record Sample(Attitude attitude, Vec3 velocity, Vec3 radial) {}

    private static Vector3d lastPosition;
    private static SubLevel lastShip;
    private static Vec3 velocity = Vec3.ZERO;
    private static Vec3 radial = new Vec3(0, 1, 0);
    private static long radialTick = Long.MIN_VALUE;

    private NavigationTelemetry() {}

    static void reset() {
        lastPosition = null;
        lastShip = null;
        velocity = Vec3.ZERO;
        radial = new Vec3(0, 1, 0);
        radialTick = Long.MIN_VALUE;
    }

    static void tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        SubLevel ship = SpaceShipIntegration.containing(player);
        if (ship != null) {
            var position = ship.logicalPose().position();
            Vector3d now = new Vector3d(position.x(), position.y(), position.z());
            if (lastShip == ship && lastPosition != null) {
                Vector3d delta = now.sub(lastPosition, new Vector3d());
                if (delta.length() < 500.0) {
                    Vec3 measured = new Vec3(delta.x * 20.0, delta.y * 20.0, delta.z * 20.0);
                    velocity = velocity.scale(0.5).add(measured.scale(0.5));
                }
            } else {
                velocity = Vec3.ZERO;
            }
            lastPosition = now;
        } else {
            lastPosition = null;
            Vec3 motion = player.getRootVehicle().getDeltaMovement();
            velocity = new Vec3(motion.x * 20.0, motion.y * 20.0, motion.z * 20.0);
        }
        lastShip = ship;
        if (mc.level.getGameTime() - radialTick >= 10L) {
            radialTick = mc.level.getGameTime();
            radial = computeRadial(player);
        }
    }

    static Sample sample(LocalPlayer player, float partialTick) {
        SubLevel ship = SpaceShipIntegration.containing(player);
        Entity subject = player.getRootVehicle();
        Attitude attitude = null;
        if (ship != null && Sable.HELPER.getContaining(subject) != null) {
            Quaterniond orientation = ship instanceof ClientSubLevel clientShip
                    ? new Quaterniond(clientShip.renderPose(partialTick).orientation())
                    : new Quaterniond(ship.logicalPose().orientation());
            double yaw = Math.toRadians(subject.getViewYRot(partialTick));
            Vector3d nose = orientation.transform(-Math.sin(yaw), 0.0, Math.cos(yaw), new Vector3d());
            Vector3d up = orientation.transform(0.0, 1.0, 0.0, new Vector3d());
            attitude = Attitude.fromNoseUp(new Vec3(nose.x, nose.y, nose.z), new Vec3(up.x, up.y, up.z));
        }
        if (attitude == null) {
            attitude = Attitude.ofLook(player.getViewYRot(partialTick), player.getViewXRot(partialTick));
        }
        return new Sample(attitude, velocity, radial);
    }

    private static Vec3 computeRadial(LocalPlayer player) {
        try {
            if (!SpaceConstants.isSpace(player.level())) return new Vec3(0, 1, 0);
            SpaceVec3 me = CelestialObserver.universePosition(player);
            double days = player.level().getDayTime() / 24000.0;
            Vec3 best = null;
            double bestScore = 0.0;
            for (CelestialGravity.GravitySource source : CelestialGravity.sourcesAtTime(days)) {
                SpaceVec3 d = me.subtract(source.absolutePosition());
                double r2 = d.x() * d.x() + d.y() * d.y() + d.z() * d.z();
                if (r2 < 1.0) continue;
                double score = source.massKg() * Math.max(source.gravityScale(), 1.0e-9) / r2;
                if (score > bestScore) {
                    bestScore = score;
                    best = new Vec3(d.x(), d.y(), d.z()).normalize();
                }
            }
            return best == null ? new Vec3(0, 1, 0) : best;
        } catch (RuntimeException e) {
            return new Vec3(0, 1, 0);
        }
    }
}
