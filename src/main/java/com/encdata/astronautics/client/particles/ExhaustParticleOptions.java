package com.encdata.astronautics.client.particles;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

public record ExhaustParticleOptions(ParticleType<ExhaustParticleOptions> type, float scale,
                                    float startupProgress) implements ParticleOptions {
    public ExhaustParticleOptions(ParticleType<ExhaustParticleOptions> type, float scale) {
        this(type, scale, 1.0F);
    }

    @Override
    public ParticleType<ExhaustParticleOptions> getType() {
        return type;
    }

    public static final class Type extends ParticleType<ExhaustParticleOptions> {
        private final MapCodec<ExhaustParticleOptions> codec;
        private final StreamCodec<RegistryFriendlyByteBuf, ExhaustParticleOptions> streamCodec;

        public Type() {
            super(true);
            this.codec = RecordCodecBuilder.mapCodec(instance -> instance.group(
                    Codec.FLOAT.fieldOf("scale").forGetter(ExhaustParticleOptions::scale),
                    Codec.FLOAT.optionalFieldOf("startup_progress", 1.0F)
                            .forGetter(ExhaustParticleOptions::startupProgress))
                    .apply(instance, (scale, startupProgress) ->
                            new ExhaustParticleOptions(this, scale, startupProgress)));
            this.streamCodec = StreamCodec.composite(
                    ByteBufCodecs.FLOAT, ExhaustParticleOptions::scale,
                    ByteBufCodecs.FLOAT, ExhaustParticleOptions::startupProgress,
                    (scale, startupProgress) -> new ExhaustParticleOptions(this, scale, startupProgress)).cast();
        }

        @Override
        public MapCodec<ExhaustParticleOptions> codec() {
            return codec;
        }

        @Override
        public StreamCodec<? super RegistryFriendlyByteBuf, ExhaustParticleOptions> streamCodec() {
            return streamCodec;
        }
    }
}
