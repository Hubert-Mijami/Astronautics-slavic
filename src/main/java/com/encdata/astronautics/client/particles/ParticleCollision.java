package com.encdata.astronautics.client.particles;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

final class ParticleCollision {
    private ParticleCollision() {}

    static Hit sweep(Level level, AABB bounds, Vec3 movement, SubLevel ignoredSubLevel) {
        Vec3 center = bounds.getCenter();
        Vector3d start = new Vector3d(center.x, center.y, center.z);
        Vector3d delta = new Vector3d(movement.x, movement.y, movement.z);
        double radius = Math.max(bounds.getXsize(), Math.max(bounds.getYsize(), bounds.getZsize())) * 0.5;
        AABB swept = bounds.expandTowards(movement);
        ParticleCollisionMath.Hit worldHit = scan(level, start, delta, radius, swept,
                level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
        Hit best = worldHit == null ? null
                : new Hit(worldHit.fraction(), movement.scale(worldHit.fraction()), normal(worldHit));

        for (SubLevel subLevel : Sable.HELPER.getAllIntersecting(level, new BoundingBox3d(swept))) {
            if (subLevel == ignoredSubLevel || subLevel.isRemoved()) continue;
            var pose = subLevel.logicalPose();
            Vector3d localStart = subLevel.lastPose().transformPositionInverse(new Vector3d(start));
            Vector3d localEnd = pose.transformPositionInverse(new Vector3d(start).add(delta));
            Vector3d localDelta = new Vector3d(localEnd).sub(localStart);
            double localRadius = radius / ParticleScale.valid(pose.scale().x());
            AABB localBounds = new AABB(localStart.x, localStart.y, localStart.z,
                    localEnd.x, localEnd.y, localEnd.z).inflate(localRadius);
            var plot = subLevel.getPlot().getBoundingBox();
            AABB plotBounds = new AABB(plot.minX(), plot.minY(), plot.minZ(),
                    plot.maxX() + 1.0, plot.maxY() + 1.0, plot.maxZ() + 1.0);
            if (!localBounds.intersects(plotBounds)) continue;
            localBounds = localBounds.intersect(plotBounds);
            ParticleCollisionMath.Hit hit = scan(level, localStart, localDelta, localRadius, localBounds,
                    plot.minY(), plot.maxY());
            if (hit == null || best != null && hit.fraction() >= best.fraction()) continue;
            Vec3 localNormal = normal(hit);
            Vector3d hitNormal = pose.transformNormal(
                    new Vector3d(localNormal.x, localNormal.y, localNormal.z)).normalize();
            Vector3d hitPosition = pose.transformPosition(new Vector3d(localStart).fma(hit.fraction(), localDelta));
            best = new Hit(hit.fraction(),
                    new Vec3(hitPosition.x - center.x, hitPosition.y - center.y, hitPosition.z - center.z),
                    new Vec3(hitNormal.x, hitNormal.y, hitNormal.z));
        }
        return best;
    }

    private static ParticleCollisionMath.Hit scan(Level level, Vector3d start, Vector3d movement, double radius,
                                                   AABB bounds, int minY, int maxY) {
        if (movement.lengthSquared() < 1.0e-20) return null;
        AABB candidates = bounds.inflate(radius);
        int x0 = (int) Math.floor(candidates.minX);
        int x1 = (int) Math.floor(candidates.maxX);
        int z0 = (int) Math.floor(candidates.minZ);
        int z1 = (int) Math.floor(candidates.maxZ);
        int y0 = Math.max(minY, (int) Math.floor(candidates.minY));
        int y1 = Math.min(maxY, (int) Math.floor(candidates.maxY));
        if (y0 > y1) return null;

        ParticleCollisionMath.Hit closest = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (!level.hasChunkAt(pos.set(x, y, z))) continue;
                    var state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    for (AABB box : state.getCollisionShape(level, pos).toAabbs()) {
                        ParticleCollisionMath.Hit hit = ParticleCollisionMath.sweep(start, movement,
                                box.minX + x, box.minY + y, box.minZ + z,
                                box.maxX + x, box.maxY + y, box.maxZ + z, radius);
                        if (hit != null && (closest == null || hit.fraction() < closest.fraction())) closest = hit;
                    }
                }
            }
        }
        return closest;
    }

    private static Vec3 normal(ParticleCollisionMath.Hit hit) {
        return switch (hit.normalAxis()) {
            case 0 -> new Vec3(hit.normalSign(), 0.0, 0.0);
            case 1 -> new Vec3(0.0, hit.normalSign(), 0.0);
            default -> new Vec3(0.0, 0.0, hit.normalSign());
        };
    }

    record Hit(double fraction, Vec3 movement, Vec3 normal) {}
}
