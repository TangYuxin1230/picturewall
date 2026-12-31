package com.rong.picturewall;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.resources.ResourceLocation;

public record SetImagePayload(BlockPos pos, String source, ImageCrop crop) implements CustomPacketPayload {
   public static final Type<SetImagePayload> ID = new Type(ResourceLocation.fromNamespaceAndPath("picturewall", "set_image"));
   public static final StreamCodec<RegistryFriendlyByteBuf, SetImagePayload> CODEC = StreamCodec.composite(
      BlockPos.STREAM_CODEC,
      SetImagePayload::pos,
      ByteBufCodecs.stringUtf8(2048),
      SetImagePayload::source,
      ByteBufCodecs.VAR_INT,
      payload -> payload.crop().left(),
      ByteBufCodecs.VAR_INT,
      payload -> payload.crop().top(),
      ByteBufCodecs.VAR_INT,
      payload -> payload.crop().right(),
      ByteBufCodecs.VAR_INT,
      payload -> payload.crop().bottom(),
      (pos, source, left, top, right, bottom) -> new SetImagePayload(pos, source, new ImageCrop(left, top, right, bottom))
   );

   public Type<? extends CustomPacketPayload> type() {
      return ID;
   }
}
