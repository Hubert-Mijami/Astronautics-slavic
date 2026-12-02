package com.encdata.astronautics.network;

import com.encdata.astronautics.Astronautics;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public record NavigationControlPayload(boolean sas, int mode, Vec3 direction, Vec3 nose)
        implements CustomPacketPayload {
    public static final Type<NavigationControlPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "navigation_control"));
    public static final StreamCodec<FriendlyByteBuf, NavigationControlPayload> STREAM_CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeBoolean(payload.sas());
                buffer.writeByte(payload.mode());
                buffer.writeVec3(payload.direction());
                buffer.writeVec3(payload.nose());
            },
            buffer -> new NavigationControlPayload(buffer.readBoolean(), buffer.readByte(),
                    buffer.readVec3(), buffer.readVec3()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
