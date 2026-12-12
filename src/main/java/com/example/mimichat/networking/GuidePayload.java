package com.example.mimichat.networking;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.CustomPayload.Id;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.util.Identifier;

/** Client-to-server request for Borya's server-authoritative movement controller. */
public record GuidePayload(String targetType) implements CustomPayload {
    public static final Id<GuidePayload> ID = new Id<>(Identifier.of("mimichat", "guide_request"));
    public static final PacketCodec<RegistryByteBuf, GuidePayload> CODEC =
            PacketCodec.tuple(PacketCodecs.STRING, GuidePayload::targetType, GuidePayload::new);

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
