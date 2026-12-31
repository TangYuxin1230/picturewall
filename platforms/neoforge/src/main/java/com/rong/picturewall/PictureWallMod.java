package com.rong.picturewall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(PictureWallMod.MOD_ID)
public class PictureWallMod {
   public static final String MOD_ID = "picturewall";
   public static final Logger LOGGER = LoggerFactory.getLogger("picturewall");

   public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
   public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
   public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES = DeferredRegister.create(
      Registries.BLOCK_ENTITY_TYPE, MOD_ID
   );

   public static final DeferredBlock<PictureFrameBlock> PICTURE_FRAME = BLOCKS.register(
      "picture_frame", () -> new PictureFrameBlock(Properties.ofFullCopy(Blocks.GLASS).strength(1.0F))
   );
   public static final DeferredItem<Item> PICTURE_FRAME_ITEM = ITEMS.register(
      "picture_frame", () -> new BlockItem(PICTURE_FRAME.get(), new Item.Properties())
   );
   public static final DeferredItem<Item> FRAME_LINKER = ITEMS.register(
      "frame_linker", () -> new FrameLinkerItem(new Item.Properties())
   );
   public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PictureFrameBlockEntity>> PICTURE_FRAME_ENTITY = BLOCK_ENTITY_TYPES.register(
      "picture_frame", () -> BlockEntityType.Builder.of(PictureFrameBlockEntity::new, PICTURE_FRAME.get()).build(null)
   );

   public PictureWallMod(IEventBus modEventBus) {
      BLOCKS.register(modEventBus);
      ITEMS.register(modEventBus);
      BLOCK_ENTITY_TYPES.register(modEventBus);
      modEventBus.addListener(this::addCreative);
      modEventBus.addListener(this::registerPayloads);
      PictureWallWebAdmin.register();
   }

   private void addCreative(BuildCreativeModeTabContentsEvent event) {
      if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
         event.accept(PICTURE_FRAME_ITEM.get());
         event.accept(FRAME_LINKER.get());
      }
   }

   private void registerPayloads(RegisterPayloadHandlersEvent event) {
      event.registrar("1").playToServer(SetImagePayload.ID, SetImagePayload.CODEC, PictureWallMod::handleSetImage);
   }

   private static void handleSetImage(SetImagePayload payload, IPayloadContext context) {
      context.enqueueWork(() -> {
         if (context.player() instanceof ServerPlayer player) {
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