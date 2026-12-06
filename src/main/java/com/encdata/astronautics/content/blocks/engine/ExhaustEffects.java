package com.encdata.astronautics.content.blocks.engine;

import com.encdata.astronautics.client.particles.ExhaustParticleOptions;
import com.encdata.astronautics.client.particles.ParticleScale;
import com.encdata.astronautics.registry.AstronauticsDamageSources;
import com.encdata.astronautics.registry.client.AstronauticsParticles;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.Objects;
import java.util.UUID;

public final class ExhaustEffects {
    private static final double VIEW_DISTANCE = 150.0;
    private static final double PARTICLE_SPACING = 0.3;
    private static final double PARTICLE_VELOCITY = 4.0;
    private static final double PLUME_SPEED_MULTIPLIER = 0.144;
    private static final int MAX_PARTICLES_PER_TICK = 14;
    private static final int BURN_INTERVAL = 5;
    private static final double BURN_SPREAD = 0.04;

    private ExhaustEffects() {}

    public static void sample(ServerLevel level, BlockPos blockPos, Vec3 exit, Vec3 direction,
                              EmitterState emitter) {
        long gameTime = level.getGameTime();
        if (emitter.hasSample && emitter.lastGameTime == gameTime) return;
        if (direction.lengthSqr() < 1.0e-12) {
            emitter.reset();
            return;
        }
        direction = direction.normalize();
        SubLevel ship = Sable.HELPER.getContaining(level, blockPos);
        Vec3 worldExit = ship == null ? exit : Sable.HELPER.projectOutOfSubLevel(level, exit);
        Vec3 worldDirection = ship == null ? direction
                : Sable.HELPER.projectOutOfSubLevel(level, exit.add(direction)).subtract(worldExit).normalize();
        UUID subLevelId = ship == null ? null : ship.getUniqueId();
        boolean hasPrevious = emitter.hasSample && Objects.equals(emitter.subLevelId, subLevelId)
                && emitter.lastGameTime + 1 == gameTime;
        if (!hasPrevious) emitter.resetEmission();
        emitter.hasPreviousSample = hasPrevious;
        if (hasPrevious) {
            emitter.previousWorldPosition = emitter.worldPosition;
            emitter.previousWorldDirection = emitter.worldDirection;
            emitter.previousNozzleVelocity = emitter.nozzleVelocity;
        }
        Vec3 finiteDifferenceVelocity = hasPrevious ? worldExit.subtract(emitter.worldPosition) : Vec3.ZERO;
        Vec3 nozzleVelocity = sampleNozzleVelocity(level, exit, ship, finiteDifferenceVelocity);
        emitter.worldPosition = worldExit;
        emitter.worldDirection = worldDirection;
        emitter.nozzleVelocity = nozzleVelocity;
        emitter.subLevelId = subLevelId;
        emitter.lastGameTime = gameTime;
        emitter.hasSample = true;
    }

    public static void emit(ServerLevel level, BlockPos blockPos, Vec3 exit, Vec3 direction, double power,
                            double size, float startupProgress, EmitterState emitter) {
        sample(level, blockPos, exit, direction, emitter);
        if (power <= 0.0 || direction.lengthSqr() < 1.0e-12) {
            emitter.resetEmission();
            return;
        }

        RandomSource random = level.getRandom();
        SubLevel ship = Sable.HELPER.getContaining(level, blockPos);
        Vec3 worldExit = emitter.worldPosition;
        Vec3 worldDirection = emitter.worldDirection;
        boolean hasPrevious = emitter.hasPreviousSample;
        Vec3 previousPosition = hasPrevious ? emitter.previousWorldPosition : worldExit;
        Vec3 previousDirection = hasPrevious ? emitter.previousWorldDirection : worldDirection;
        Vec3 nozzleVelocity = emitter.nozzleVelocity;
        Vec3 previousVelocity = hasPrevious ? emitter.previousNozzleVelocity : nozzleVelocity;

        double subLevelScale = ship == null ? 1.0 : ParticleScale.valid(ship.logicalPose().scale().x());
        double speedPerTick = PARTICLE_VELOCITY * power;
        float plumeScale = 1.0F;
        double startupDensityScale = 0.7 + 0.3 * Math.clamp(startupProgress, 0.0F, 1.0F);
        double density = speedPerTick / PARTICLE_SPACING * startupDensityScale;
        double emission = density + emitter.emissionCarry;
        int particleCount = Math.min(MAX_PARTICLES_PER_TICK, (int) emission);
        emitter.emissionCarry = particleCount == MAX_PARTICLES_PER_TICK ? 0.0 : emission - particleCount;

        for (int i = 0; i < particleCount; i++) {
            double t = hasPrevious ? (i + 0.5) / particleCount : 1.0;
            Vec3 sampleDirection = slerp(previousDirection, worldDirection, t);
            Vec3 samplePosition = hasPrevious
                    ? hermite(previousPosition, previousVelocity, worldExit, nozzleVelocity, t)
                    : worldExit;
            Vec3 sampleVelocity = previousVelocity.lerp(nozzleVelocity, t);
            double ageOffset = 1.0 - t;
            samplePosition = samplePosition.add(sampleVelocity.scale(ageOffset))
                    .add(sampleDirection.scale(speedPerTick * PLUME_SPEED_MULTIPLIER * subLevelScale * ageOffset));
            Vec3 particleVelocity = sampleDirection.scale(speedPerTick);

            Vec3 spawnPosition = samplePosition;
            if (ship != null) {
                Vector3d localPosition = ship.logicalPose().transformPositionInverse(
                        new Vector3d(samplePosition.x, samplePosition.y, samplePosition.z));
                Vector3d localDirection = ship.logicalPose().transformNormalInverse(
                        new Vector3d(sampleDirection.x, sampleDirection.y, sampleDirection.z)).normalize();
                spawnPosition = new Vec3(localPosition.x, localPosition.y, localPosition.z);
                particleVelocity = new Vec3(localDirection.x, localDirection.y, localDirection.z)
                        .scale(speedPerTick);
            }
            send(level, AstronauticsParticles.EXHAUST_PLUME.get(), plumeScale, startupProgress,
                    spawnPosition, particleVelocity, samplePosition);
        }

        double range = (16.0 + 26.0 * power) * Math.sqrt(size);
        BlockHitResult hit = level.clip(new ClipContext(worldExit, worldExit.add(worldDirection.scale(range)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, net.minecraft.world.phys.shapes.CollisionContext.empty()));
        double hitDistance = hit.getLocation().distanceTo(worldExit);
        boolean hitOnRay = hit.getType() == HitResult.Type.BLOCK && hitDistance <= range + 1.0e-4;
        double burnLength = hitOnRay ? hitDistance : range;
        burnEntities(level, worldExit, worldDirection, burnLength, power, size);
        if (hitOnRay) {
            double closeness = 1.0 - hitDistance / range;
            Vec3 normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
            Vec3 surfaceA = perpendicular(normal);
            Vec3 surfaceB = normal.cross(surfaceA);
            int spread = (int) Math.ceil((1 + 2 * size) * closeness * (0.5 + power));
            for (int i = 0; i < spread; i++) {
                double angle = random.nextDouble() * Math.PI * 2;
                Vec3 out = surfaceA.scale(Math.cos(angle)).add(surfaceB.scale(Math.sin(angle)));
                Vec3 at = hit.getLocation().add(normal.scale(0.4 + random.nextDouble() * 0.4))
                        .add(out.scale(random.nextDouble() * size));
                double speed = (0.25 + 0.45 * closeness) * (0.6 + power) * (0.7 + random.nextDouble() * 0.6);
                send(level, AstronauticsParticles.EXHAUST_CLOUD.get(), (float) (size * (0.9 + 0.8 * closeness)),
                        at, out.scale(speed).add(normal.scale(0.04)), at);
            }

            if (closeness > 0.6 && random.nextDouble() < power) {
                double angle = random.nextDouble() * Math.PI * 2;
                Vec3 out = surfaceA.scale(Math.cos(angle)).add(surfaceB.scale(Math.sin(angle)));
                Vec3 at = hit.getLocation().add(normal.scale(0.3));
                send(level, AstronauticsParticles.EXHAUST_PLUME.get(), plumeScale,
                        at, out.scale(0.5 * speedPerTick), at);
            }
        }
    }

    public static final class EmitterState {
        private Vec3 worldPosition;
        private Vec3 worldDirection;
        private Vec3 nozzleVelocity;
        private Vec3 previousWorldPosition;
        private Vec3 previousWorldDirection;
        private Vec3 previousNozzleVelocity;
        private UUID subLevelId;
        private long lastGameTime;
        private double emissionCarry;
        private boolean hasPreviousSample;
        private boolean hasSample;

        public void resetEmission() {
            emissionCarry = 0.0;
        }

        public void reset() {
            worldPosition = null;
            worldDirection = null;
            nozzleVelocity = null;
            previousWorldPosition = null;
            previousWorldDirection = null;
            previousNozzleVelocity = null;
            subLevelId = null;
            lastGameTime = 0;
            resetEmission();
            hasPreviousSample = false;
            hasSample = false;
        }
    }

    private static void burnEntities(ServerLevel level, Vec3 exit, Vec3 direction, double length, double power,
                                     double size) {
        if (level.getRandom().nextInt(BURN_INTERVAL) != 0 || length <= 0.0) return;
        Vec3 end = exit.add(direction.scale(length));
        double maxRadius = size * 0.5 + length * BURN_SPREAD + 0.5;
        AABB area = new AABB(exit, end).inflate(maxRadius);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, area, LivingEntity::isAlive)) {
            Vec3 center = entity.getBoundingBox().getCenter();
            Vec3 offset = center.subtract(exit);
            double along = offset.dot(direction);
            if (along < -0.5 || along > length) continue;
            double radius = size * 0.5 + Math.max(0.0, along) * BURN_SPREAD + entity.getBbWidth() * 0.5;
            if (offset.subtract(direction.scale(along)).lengthSqr() > radius * radius) continue;
            double falloff = 1.0 - Math.max(0.0, along) / length;
            float damage = (float) Math.max(1.0, (2.0 + 6.0 * power) * Math.max(0.6, size) * falloff);
            if (entity.hurt(AstronauticsDamageSources.exhaust(level), damage)) {
                entity.igniteForSeconds((float) (2.0 + 3.0 * falloff));
                entity.push(direction.x * 0.25 * power * falloff, direction.y * 0.25 * power * falloff,
                        direction.z * 0.25 * power * falloff);
                entity.hurtMarked = true;
            }
        }
    }

    private static Vec3 hermite(Vec3 from, Vec3 fromVelocity, Vec3 to, Vec3 toVelocity, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return from.scale(2 * t3 - 3 * t2 + 1)
                .add(fromVelocity.scale(t3 - 2 * t2 + t))
                .add(to.scale(-2 * t3 + 3 * t2))
                .add(toVelocity.scale(t3 - t2));
    }

    private static Vec3 slerp(Vec3 from, Vec3 to, double t) {
        double dot = Math.clamp(from.dot(to), -1.0, 1.0);
        if (dot > 0.9995) return from.lerp(to, t).normalize();
        if (dot < -0.9995) {
            Vec3 axis = perpendicular(from);
            double angle = Math.PI * t;
            return from.scale(Math.cos(angle)).add(axis.scale(Math.sin(angle))).normalize();
        }
        double angle = Math.acos(dot);
        double denominator = Math.sin(angle);
        return from.scale(Math.sin((1.0 - t) * angle) / denominator)
                .add(to.scale(Math.sin(t * angle) / denominator)).normalize();
    }

    private static Vec3 sampleNozzleVelocity(ServerLevel level, Vec3 localExit, SubLevel ship, Vec3 fallback) {
        if (ship == null) return Vec3.ZERO;
        try {
            Vec3 velocity = Sable.HELPER.getVelocity(level, localExit).scale(1.0 / 20.0);
            if (Double.isFinite(velocity.x) && Double.isFinite(velocity.y) && Double.isFinite(velocity.z)) {
                return velocity;
            }
        } catch (RuntimeException ignored) {
            return fallback;
        }
        return fallback;
    }

    private static void send(ServerLevel level, ParticleType<ExhaustParticleOptions> type,
                             float scale, Vec3 at, Vec3 velocity, Vec3 worldAt) {
        send(level, type, scale, 1.0F, at, velocity, worldAt);
    }

    private static void send(ServerLevel level, ParticleType<ExhaustParticleOptions> type,
                             float scale, float startupProgress, Vec3 at, Vec3 velocity, Vec3 worldAt) {
        ExhaustParticleOptions options = new ExhaustParticleOptions(type, scale, startupProgress);
        for (ServerPlayer player : level.players()) {
            if (player.position().distanceToSqr(worldAt) > VIEW_DISTANCE * VIEW_DISTANCE) continue;
            level.sendParticles(player, options, true, at.x, at.y, at.z, 0, velocity.x, velocity.y, velocity.z, 1.0);
        }
    }

    private static Vec3 perpendicular(Vec3 v) {
        Vec3 axis = Math.abs(v.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        return v.cross(axis).normalize();
    }

}
