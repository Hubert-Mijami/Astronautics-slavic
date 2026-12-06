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
import net.minecraft.world.phys.Vec3;

public class LeakCloudParticle extends TextureSheetParticle implements ParticleSubLevelKickable {
    private final SpriteSet sprites;
    private Vec3 inheritedVelocity = Vec3.ZERO;
    private Vec3 anchor;
    private float ownerScale = 1.0F;

    private LeakCloudParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd,
                              SpriteSet sprites) {
        super(level, x, y, z, xd, yd, zd);
        this.sprites = sprites;
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        this.lifetime = 40 + this.random.nextInt(12);
        this.gravity = 0.0F;
        this.friction = 0.94F;
        this.hasPhysics = true;
        this.alpha = 0.85F;
        this.setColor(0.82F, 0.85F, 0.88F);
        this.quadSize = 0.22F;
        this.setSize(0.16F, 0.16F);
        SubLevel owner = Sable.HELPER.getContaining(level, new Vec3(x, y, z));
        if (owner != null) {
            ownerScale = (float) ParticleScale.valid(owner.logicalPose().scale().x());
            anchor = new Vec3(x, y, z);
        }
        this.pickSprite(sprites);
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }

        SubLevel owner = ((ParticleExtension) this).sable$getTrackingSubLevel();
        if (owner != null && !owner.isRemoved()) {
            ownerScale = (float) ParticleScale.valid(owner.logicalPose().scale().x());
        }
        this.quadSize = ownerScale * (0.22F + 0.58F * this.age / this.lifetime);
        this.alpha = 0.85F * (1.0F - (float) this.age / this.lifetime);
        this.move(this.xd, this.yd, this.zd);
        this.xd *= this.friction;
        this.yd *= this.friction;
        this.zd *= this.friction;
        this.pickSprite(sprites);
    }

    @Override
    public void move(double dx, double dy, double dz) {
        Vec3 movement = new Vec3(dx, dy, dz).add(inheritedVelocity);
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
            movement = hit.movement().add(normal.scale(1.0e-5 * ownerScale));
            this.onGround = normal.y > 0.6;
            collide(normal);
            double inheritedNormal = inheritedVelocity.dot(normal);
            if (inheritedNormal < 0.0) inheritedVelocity = inheritedVelocity.subtract(normal.scale(inheritedNormal));
        }

        this.setBoundingBox(this.getBoundingBox().move(movement));
        this.setLocationFromBoundingbox();

        if (owner != null && anchor != null && !owner.isRemoved()) {
            Vec3 localPosition = owner.logicalPose().transformPositionInverse(new Vec3(this.x, this.y, this.z));
            if (localPosition.distanceToSqr(anchor) > 0.25) detach(localPosition);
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
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    private void collide(Vec3 normal) {
        Vec3 velocity = new Vec3(xd, yd, zd);
        double normalSpeed = velocity.dot(normal);
        if (normalSpeed >= 0.0) return;
        Vec3 tangent = velocity.subtract(normal.scale(normalSpeed)).scale(0.7);
        Vec3 reflected = tangent.subtract(normal.scale(normalSpeed * 0.15));
        xd = reflected.x;
        yd = reflected.y;
        zd = reflected.z;
    }

    private void detach(Vec3 localPosition) {
        try {
            Vec3 velocity = Sable.HELPER.getVelocity(this.level, localPosition).scale(0.05);
            if (Double.isFinite(velocity.x) && Double.isFinite(velocity.y) && Double.isFinite(velocity.z)) {
                inheritedVelocity = velocity;
            }
        } catch (RuntimeException ignored) {
        }
        ((ParticleExtension) this).sable$setTrackingSubLevel(null, new Vec3(this.x, this.y, this.z));
        anchor = null;
    }

    public static final class Provider implements ParticleProvider<net.minecraft.core.particles.SimpleParticleType> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(net.minecraft.core.particles.SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z, double xd, double yd, double zd) {
            return new LeakCloudParticle(level, x, y, z, xd, yd, zd, sprites);
        }
    }
}
