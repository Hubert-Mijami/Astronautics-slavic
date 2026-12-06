package com.encdata.astronautics.client.particles;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.particle.ParticleSubLevelKickable;
import dev.ryanhcode.sable.mixinterface.particle.ParticleExtension;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class ExhaustPlumeParticle extends TextureSheetParticle implements ParticleSubLevelKickable {
    private static final int FLAME_FRAMES = 9;
    private static final int SMOKE_FRAMES = 5;
    private static final int TOTAL_FRAMES = FLAME_FRAMES + SMOKE_FRAMES;
    private static final float PLUME_SPEED_MULTIPLIER = 0.144F;
    private static final float PLUME_FRICTION = 0.99F;
    private static final float SMOKE_FRICTION = 0.96F;
    private static final float SMOKE_SPREAD = 0.15F;
    private static final float SMOKE_BASE_LIFT = 0.02F;

    private enum State {
        FLAME, SMOKE
    }

    private final SpriteSet sprites;
    private final int smokeTransitionAge;
    private Vec3 anchor;
    private final Vec3 spreadDirection;
    private final float spreadMagnitude;
    private final float smokeLift;
    private Vec3 inheritedVelocity = Vec3.ZERO;
    private Vec3 sableResolvedSpreadDirection;
    private State state = State.FLAME;
    private float baseSize;
    private float smokeSizeOffset;
    private final float currentSpeedMultiplier;
    private float currentFriction = PLUME_FRICTION;
    private float ownerScale = 1.0F;
    private boolean hasCollided;

    private ExhaustPlumeParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd,
                                 ExhaustParticleOptions options, SpriteSet sprites) {
        super(level, x, y, z, xd, yd, zd);
        this.sprites = sprites;
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        float startupProgress = Mth.clamp(options.startupProgress(), 0.0F, 1.0F);
        this.baseSize = 0.4F * options.scale() * Mth.lerp(startupProgress, 1.7F, 1.0F);
        this.smokeTransitionAge = 16 + this.random.nextInt(6);
        this.lifetime = this.smokeTransitionAge + 26 + this.random.nextInt(9);
        this.quadSize = this.baseSize;
        this.hasPhysics = true;
        this.gravity = 0.0F;
        float ignitionSpread = Mth.lerp(startupProgress, 4.0F, 1.0F);
        this.xd += randomSpread() * ignitionSpread;
        this.yd += randomSpread() * ignitionSpread;
        this.zd += randomSpread() * ignitionSpread;
        this.currentSpeedMultiplier = PLUME_SPEED_MULTIPLIER * Mth.lerp(startupProgress, 1.45F, 1.0F);

        Vec3 initialVelocity = new Vec3(this.xd, this.yd, this.zd).normalize();
        Vec3 nonParallel = new Vec3(1, 0, 0);
        if (Math.abs(initialVelocity.dot(nonParallel)) > 0.99) nonParallel = new Vec3(0, 1, 0);
        Vec3 u = initialVelocity.cross(nonParallel).normalize();
        Vec3 v = initialVelocity.cross(u).normalize();
        double angle = this.random.nextDouble() * Math.PI * 2.0;
        this.spreadDirection = u.scale(Math.cos(angle)).add(v.scale(Math.sin(angle)));
        this.spreadMagnitude = (0.1F + this.random.nextFloat() * 0.7F)
                * Mth.lerp(startupProgress, 2.0F, 1.0F);
        this.smokeLift = SMOKE_BASE_LIFT - 0.01F + this.random.nextFloat() * 0.04F;

        SubLevel owner = Sable.HELPER.getContaining(level, new Vec3(x, y, z));
        if (owner == null) {
            this.anchor = null;
        } else {
            this.ownerScale = (float) ParticleScale.valid(owner.logicalPose().scale().x());
            this.anchor = new Vec3(x, y, z);
        }
        this.setSize(0.2F * this.ownerScale, 0.2F * this.ownerScale);
        this.pickSprite();
    }

    @Override
    public void tick() {
        updateOwnerScale();
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;

        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }

        SubLevel trackedSubLevel = ((ParticleExtension) this).sable$getTrackingSubLevel();
        if (trackedSubLevel != null) {
            this.sableResolvedSpreadDirection = trackedSubLevel.logicalPose()
                    .transformNormal(this.spreadDirection).normalize();
        }
        this.move(this.xd * this.currentSpeedMultiplier, this.yd * this.currentSpeedMultiplier,
                this.zd * this.currentSpeedMultiplier);

        if (this.state == State.FLAME && this.age >= this.smokeTransitionAge) {
            float transitionProgress = this.age / (float) this.lifetime;
            float flameSize = this.baseSize + (float) Math.pow(transitionProgress, 0.8F) * 2.0F;
            this.state = State.SMOKE;
            this.setColor(1.0F, 1.0F, 1.0F);
            this.baseSize *= 1.2F;
            this.smokeSizeOffset = flameSize - (this.baseSize - transitionProgress * 2.0F + 2.5F);
            this.currentFriction = SMOKE_FRICTION;
        }
        if (this.state == State.SMOKE) this.yd += this.smokeLift;

        float progress = this.age / (float) this.lifetime;
        if (this.state == State.FLAME) {
            this.quadSize = (this.baseSize + (float) Math.pow(progress, 0.8F) * 2.0F)
                    * this.ownerScale;
        } else {
            float transitionProgress = this.smokeTransitionAge / (float) this.lifetime;
            float sizeOffset = this.smokeSizeOffset * (1.0F - progress) / (1.0F - transitionProgress);
            this.quadSize = (this.baseSize - progress * 2.0F + 2.5F + sizeOffset)
                    * this.ownerScale;
        }

        int preSmokeAge = this.smokeTransitionAge - 5;
        if (this.age >= preSmokeAge && !this.hasCollided) {
            float smokeProgress = (this.age - preSmokeAge) / (float) (this.lifetime - preSmokeAge);
            float spread = (0.8F - smokeProgress) * this.spreadMagnitude * SMOKE_SPREAD;
            Vec3 direction = this.sableResolvedSpreadDirection == null
                    ? this.spreadDirection : this.sableResolvedSpreadDirection;
            this.xd += direction.x * spread;
            this.yd += direction.y * spread;
            this.zd += direction.z * spread;
        }

        this.xd *= this.currentFriction;
        this.yd *= this.currentFriction;
        this.zd *= this.currentFriction;
        this.pickSprite();
    }

    @Override
    public void move(double dx, double dy, double dz) {
        Vec3 movement = new Vec3(dx, dy, dz).add(this.inheritedVelocity);
        SubLevel owner = ((ParticleExtension) this).sable$getTrackingSubLevel();
        Vec3 position = new Vec3(this.x, this.y, this.z);
        if (owner != null && !owner.isRemoved()) {
            Vec3 local = owner.lastPose().transformPositionInverse(position);
            movement = movement.add(owner.logicalPose().transformPosition(local).subtract(position));
        }

        ParticleCollision.Hit hit = ParticleCollision.sweep(this.level, this.getBoundingBox(), movement, owner);
        this.onGround = false;
        if (hit != null) {
            Vec3 normal = hit.normal();
            movement = hit.movement().add(normal.scale(1.0e-5 * this.ownerScale));
            this.onGround = normal.y > 0.6;
            this.hasCollided = true;
            collide(normal);
            double inheritedNormal = this.inheritedVelocity.dot(normal);
            if (inheritedNormal < 0.0) {
                this.inheritedVelocity = this.inheritedVelocity.subtract(normal.scale(inheritedNormal));
            }
        }

        this.setBoundingBox(this.getBoundingBox().move(movement));
        this.setLocationFromBoundingbox();

        if (owner != null && this.anchor != null && !owner.isRemoved()) {
            Vec3 localPosition = owner.logicalPose().transformPositionInverse(new Vec3(this.x, this.y, this.z));
            if (localPosition.distanceToSqr(this.anchor) > 0.25) detach(localPosition);
        }
    }

    @Override
    public boolean sable$shouldKickFromTracking() {
        return true;
    }

    @Override
    public boolean sable$shouldCollideWithTrackingSubLevel() {
        return false;
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_LIT;
    }

    @Override
    public int getLightColor(float partialTick) {
        return 0xF000F0;
    }

    private void updateOwnerScale() {
        SubLevel owner = ((ParticleExtension) this).sable$getTrackingSubLevel();
        if (owner == null || owner.isRemoved()) return;
        this.ownerScale = (float) ParticleScale.valid(owner.logicalPose().scale().x());
        this.setSize(0.2F * this.ownerScale, 0.2F * this.ownerScale);
    }

    private void detach(Vec3 localPosition) {
        try {
            Vec3 velocity = Sable.HELPER.getVelocity(this.level, localPosition).scale(0.05);
            if (Double.isFinite(velocity.x) && Double.isFinite(velocity.y) && Double.isFinite(velocity.z)) {
                this.inheritedVelocity = velocity;
            }
        } catch (RuntimeException ignored) {
        }
        ((ParticleExtension) this).sable$setTrackingSubLevel(null, new Vec3(this.x, this.y, this.z));
        this.anchor = null;
    }

    private void collide(Vec3 normal) {
        Vec3 velocity = new Vec3(this.xd, this.yd, this.zd);
        double speed = velocity.length();
        double dot = velocity.dot(normal);
        if (dot >= 0.0 || speed < 1.0e-8) return;
        Vec3 tangent = velocity.subtract(normal.scale(dot));
        Vec3 axis = Math.abs(normal.y) < 0.85 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 side = normal.cross(axis).normalize();
        Vec3 secondSide = normal.cross(side).normalize();
        double angle = this.random.nextDouble() * Math.PI * 2.0;
        Vec3 spread = side.scale(Math.cos(angle)).add(secondSide.scale(Math.sin(angle)));
        Vec3 result = tangent.scale(0.86)
                .add(normal.scale(-dot * 0.18))
                .add(spread.scale(Math.min(speed * 0.28, -dot * 0.35)));
        if (result.lengthSqr() > speed * speed * 0.81) result = result.normalize().scale(speed * 0.9);
        this.xd = result.x;
        this.yd = result.y;
        this.zd = result.z;
    }

    private float randomSpread() {
        return (this.random.nextFloat() * 2.0F - 1.0F) * 0.05F;
    }

    private void pickSprite() {
        int frame;
        if (this.state == State.FLAME) {
            frame = Mth.clamp(this.age * FLAME_FRAMES / this.smokeTransitionAge, 0, FLAME_FRAMES - 1);
        } else {
            int smokeAge = this.age - this.smokeTransitionAge;
            int smokeLength = this.lifetime - this.smokeTransitionAge;
            int smokeFrame = smokeLength <= 0 ? 0 : smokeAge * SMOKE_FRAMES / smokeLength;
            frame = FLAME_FRAMES + Mth.clamp(smokeFrame, 0, SMOKE_FRAMES - 1);
        }
        this.setSprite(this.sprites.get(frame, TOTAL_FRAMES));
    }

    public static final class Provider implements ParticleProvider<ExhaustParticleOptions> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Nullable
        @Override
        public Particle createParticle(ExhaustParticleOptions options, ClientLevel level, double x, double y, double z,
                                       double xd, double yd, double zd) {
            return new ExhaustPlumeParticle(level, x, y, z, xd, yd, zd, options, this.sprites);
        }
    }
}
