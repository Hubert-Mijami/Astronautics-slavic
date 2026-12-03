package com.encdata.astronautics.client.particles;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;

final class ParticleCollisionMath {
    private static final double FACE_EPSILON = 1.0e-6;

    private ParticleCollisionMath() {}

    static Hit sweep(Vector3dc start, Vector3dc movement, double minX, double minY, double minZ,
                     double maxX, double maxY, double maxZ, double radius) {
        Vec3 from = new Vec3(start.x(), start.y(), start.z());
        Vec3 delta = new Vec3(movement.x(), movement.y(), movement.z());
        AABB expanded = new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(radius);
        if (delta.lengthSqr() < 1.0e-20 || expanded.contains(from)) return null;
        Vec3 point = expanded.clip(from, from.add(delta)).orElse(null);
        if (point == null) return null;

        double fraction = point.subtract(from).dot(delta) / delta.lengthSqr();
        double distanceXMin = Math.abs(point.x - expanded.minX);
        double distanceXMax = Math.abs(point.x - expanded.maxX);
        double distanceYMin = Math.abs(point.y - expanded.minY);
        double distanceYMax = Math.abs(point.y - expanded.maxY);
        double distanceZMin = Math.abs(point.z - expanded.minZ);
        double distanceZMax = Math.abs(point.z - expanded.maxZ);
        double faceDistance = distanceXMin;
        int face = 0;
        if (distanceXMax < faceDistance) { faceDistance = distanceXMax; face = 1; }
        if (distanceYMin < faceDistance) { faceDistance = distanceYMin; face = 2; }
        if (distanceYMax < faceDistance) { faceDistance = distanceYMax; face = 3; }
        if (distanceZMin < faceDistance) { faceDistance = distanceZMin; face = 4; }
        if (distanceZMax < faceDistance) { faceDistance = distanceZMax; face = 5; }
        if (faceDistance > FACE_EPSILON) return null;

        int axis = face / 2;
        double sign = (face & 1) == 0 ? -1.0 : 1.0;
        return new Hit(fraction, axis, sign);
    }

    record Hit(double fraction, int normalAxis, double normalSign) {}
}
