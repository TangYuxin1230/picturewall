package com.rong.picturewall;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Item.Properties;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public class FrameLinkerItem extends Item {
   private final Map<ServerPlayer, FrameLinkerItem.Target> selectedFrames = new WeakHashMap<>();

   public FrameLinkerItem(Properties settings) {
      super(settings);
   }

   public InteractionResult useOn(UseOnContext context) {
      Level world = context.getLevel();
      BlockPos pos = context.getClickedPos().immutable();
      if (!world.getBlockState(pos).is(PictureWallMod.PICTURE_FRAME.get()) || !(world.getBlockEntity(pos) instanceof PictureFrameBlockEntity)) {
         return InteractionResult.PASS;
      } else if (world.isClientSide) {
         return InteractionResult.SUCCESS;
      } else {
         if (context.getPlayer() instanceof ServerPlayer player && player.getAbilities().mayBuild && !(player.distanceToSqr(pos.getCenter()) > 64.0)) {
            FrameLinkerItem.Target previous = this.selectedFrames.remove(player);
            if (previous == null) {
               this.selectedFrames.put(player, new FrameLinkerItem.Target(world, pos, world.getGameTime()));
               player.displayClientMessage(Component.translatable("picturewall.link.first_selected"), true);
               return InteractionResult.SUCCESS;
            }

            if (previous.world == world
               && world.hasChunkAt(previous.pos)
               && world.getGameTime() - previous.selectedAt <= 600L
               && !(player.distanceToSqr(previous.pos.getCenter()) > 64.0)
               && world.getBlockState(previous.pos).is(PictureWallMod.PICTURE_FRAME.get())) {
               FrameConnections.connect(player, world, previous.pos, pos);
               return InteractionResult.SUCCESS;
            }

            player.displayClientMessage(Component.translatable("picturewall.link.select_again"), true);
            return InteractionResult.SUCCESS;
         }

         return InteractionResult.FAIL;
      }
   }

   private static record Target(Level world, BlockPos pos, long selectedAt) {
   }
}
