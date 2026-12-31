package com.rong.picturewall;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber.Bus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.common.MinecraftForge;

@EventBusSubscriber(modid = PictureWallMod.MOD_ID, value = Dist.CLIENT, bus = Bus.MOD)
public class PictureWallClient {
   @SubscribeEvent
   public static void onClientSetup(FMLClientSetupEvent event) {
      MinecraftForge.EVENT_BUS.register(GameEvents.class);
   }

   @SubscribeEvent
   public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
      event.registerBlockEntityRenderer(PictureWallMod.PICTURE_FRAME_ENTITY.get(), PictureFrameBlockEntityRenderer::new);
   }

   public static class GameEvents {
      @SubscribeEvent
      public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
         Player player = event.getEntity();
         InteractionHand hand = event.getHand();
         Level world = event.getLevel();
         BlockPos pos = event.getPos();
         if (player.getItemInHand(hand).is(PictureWallMod.FRAME_LINKER.get())) {
            return;
         }
         if (world.isClientSide
            && world.getBlockState(pos).is(PictureWallMod.PICTURE_FRAME.get())
            && world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) {
            Minecraft.getInstance().setScreen(new ImageSourceScreen(pos, frame.getSource(), frame.getCrop()));
            event.setUseBlock(Event.Result.ALLOW);
            event.setUseItem(Event.Result.DENY);
            event.setCanceled(true);
         }
      }

      @SubscribeEvent
      public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
         PictureTextureCache.stopAnimations();
      }
   }
}
