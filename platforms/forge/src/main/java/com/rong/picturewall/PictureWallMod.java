package com.rong.picturewall;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.network.CustomPayloadEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.Channel;
import net.minecraftforge.network.ChannelBuilder;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(PictureWallMod.MOD_ID)
public class PictureWallMod {
   public static final String MOD_ID = "picturewall";
   public static final Logger LOGGER = LoggerFactory.getLogger("picturewall");

   public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
   public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
   public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES = DeferredRegister.create(
      ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID
   );

   public static final RegistryObject<PictureFrameBlock> PICTURE_FRAME = BLOCKS.register(
      "picture_frame", () -> new PictureFrameBlock(Properties.ofFullCopy(Blocks.GLASS).strength(1.0F))
   );
   public static final RegistryObject<Item> PICTURE_FRAME_ITEM = ITEMS.register(
      "picture_frame", () -> new BlockItem(PICTURE_FRAME.get(), new Item.Properties())
   );
   public static final RegistryObject<Item> FRAME_LINKER = ITEMS.register(
      "frame_linker", () -> new FrameLinkerItem(new Item.Properties())
   );
   public static final RegistryObject<BlockEntityType<PictureFrameBlockEntity>> PICTURE_FRAME_ENTITY = BLOCK_ENTITY_TYPES.register(
      "picture_frame", () -> BlockEntityType.Builder.of(PictureFrameBlockEntity::new, PICTURE_FRAME.get()).build(null)
   );

   public static final Channel<CustomPacketPayload> CHANNEL = ChannelBuilder.named(ResourceLocation.fromNamespaceAndPath(MOD_ID, "main"))
      .networkProtocolVersion(1)
      .payloadChannel()
      .play()
      .serverbound()
      .addMain(SetImagePayload.ID, SetImagePayload.CODEC, PictureWallMod::handleSetImage)
      .build();

   public PictureWallMod(IEventBus modEventBus) {
      BLOCKS.register(modEventBus);
      ITEMS.register(modEventBus);
      BLOCK_ENTITY_TYPES.register(modEventBus);
      modEventBus.addListener(this::addCreative);
      PictureWallWebAdmin.register();
   }

   private void addCreative(BuildCreativeModeTabContentsEvent event) {
      if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
         event.accept(PICTURE_FRAME_ITEM);
         event.accept(FRAME_LINKER);
      }
   }

   private static void handleSetImage(SetImagePayload payload, CustomPayloadEvent.Context context) {
      context.enqueueWork(() -> {
         ServerPlayer player = context.getSender();
         if (player != null) {
            updateFrame(player, payload.pos(), payload.source(), payload.crop());
         }
      });
   }

   private static void updateFrame(ServerPlayer player, BlockPos pos, String source, ImageCrop crop) {
      Level world = player.level();
      if (player.getAbilities().mayBuild && !(player.distanceToSqr(pos.getCenter()) > 64.0) && world.getBlockState(pos).is(PICTURE_FRAME.get())) {
         if (world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) {
            if ((source.isEmpty() || PictureFrameBlockEntity.isValidSource(source)) && crop.isValid()) {
               String finalSource = source;
               ImageCrop finalCrop = source.isEmpty() ? ImageCrop.NONE : crop;
               if (frame.getLinkGroup().isEmpty()) {
                  frame.setImage(source, finalCrop);
               } else {
                  for (PictureFrameBlockEntity linked : FrameConnections.collectLinkedFrames(world, frame)) {
                     linked.setImage(finalSource, finalCrop);
                  }
               }
            } else {
               player.displayClientMessage(Component.translatable("picturewall.invalid_source"), true);
            }
         }
      }
   }
}
