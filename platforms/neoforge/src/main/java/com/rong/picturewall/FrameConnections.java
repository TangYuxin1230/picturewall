package com.rong.picturewall;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class FrameConnections {
   private static final int MAX_GROUP_SIZE = 512;

   private FrameConnections() {
   }

   static boolean connect(ServerPlayer player, Level world, BlockPos firstPos, BlockPos secondPos) {
      if (world.getBlockEntity(firstPos) instanceof PictureFrameBlockEntity first && world.getBlockEntity(secondPos) instanceof PictureFrameBlockEntity second) {
         BlockState var24 = world.getBlockState(firstPos);
         BlockState secondState = world.getBlockState(secondPos);
         Direction facing = (Direction)var24.getValue(PictureFrameBlock.FACING);
         if (secondState.is(PictureWallMod.PICTURE_FRAME.get())
            && secondState.getValue(PictureFrameBlock.FACING) == facing
            && areAdjacentInFramePlane(firstPos, secondPos, facing)) {
            FrameConnections.Component firstComponent = collect(world, first);
            FrameConnections.Component secondComponent = collect(world, second);
            if (!firstComponent.overflow && !secondComponent.overflow) {
               Set<BlockPos> positions = new HashSet<>(firstComponent.positions);
               if (secondComponent.positions.stream().anyMatch(positions::contains)) {
                  player.displayClientMessage(net.minecraft.network.chat.Component.translatable("picturewall.link.already_connected"), true);
                  return false;
               }

               if (positions.size() + secondComponent.positions.size() > 512) {
                  player.displayClientMessage(net.minecraft.network.chat.Component.translatable("picturewall.link.too_large"), true);
                  return false;
               }

               PictureFrameBlockEntity firstImage = findImage(firstComponent.frames);
               PictureFrameBlockEntity secondImage = findImage(secondComponent.frames);
               if (firstImage == null
                  || secondImage == null
                  || firstImage.getSource().equals(secondImage.getSource()) && firstImage.getCrop().equals(secondImage.getCrop())) {
                  String group = UUID.randomUUID().toString();
                  PictureFrameBlockEntity imageFrame = firstImage != null ? firstImage : secondImage;
                  String source = imageFrame == null ? "" : imageFrame.getSource();
                  ImageCrop crop = imageFrame == null ? ImageCrop.NONE : imageFrame.getCrop();
                  List<BlockPos> members = new ArrayList<>(positions);
                  members.addAll(secondComponent.positions);

                  for (BlockPos pos : members) {
                     if (world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) {
                        frame.setLinkGroup(group);
                        frame.setImage(source, crop);
                     }
                  }

                  player.displayClientMessage(
                     net.minecraft.network.chat.Component.translatable("picturewall.link.connected", new Object[]{members.size()}), true
                  );
                  return true;
               }

               player.displayClientMessage(net.minecraft.network.chat.Component.translatable("picturewall.link.image_conflict"), true);
               return false;
            }

            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("picturewall.link.too_large"), true);
            return false;
         }

         player.displayClientMessage(net.minecraft.network.chat.Component.translatable("picturewall.link.not_adjacent"), true);
         return false;
      }

      player.displayClientMessage(net.minecraft.network.chat.Component.translatable("picturewall.link.invalid_frame"), true);
      return false;
   }

   private static PictureFrameBlockEntity findImage(List<PictureFrameBlockEntity> frames) {
      return frames.stream().filter(frame -> !frame.getSource().isEmpty()).findFirst().orElse(null);
   }

   static List<PictureFrameBlockEntity> collectLinkedFrames(Level world, PictureFrameBlockEntity start) {
      return collect(world, start).frames;
   }

   private static FrameConnections.Component collect(Level world, PictureFrameBlockEntity start) {
      String group = start.getLinkGroup();
      if (group.isEmpty()) {
         BlockPos pos = start.getBlockPos().immutable();
         return new FrameConnections.Component(List.of(pos), List.of(start), false);
      } else {
         ArrayDeque<BlockPos> queue = new ArrayDeque<>();
         Set<BlockPos> visited = new HashSet<>();
         List<BlockPos> positions = new ArrayList<>();
         List<PictureFrameBlockEntity> frames = new ArrayList<>();
         BlockPos origin = start.getBlockPos().immutable();
         Direction facing = (Direction)world.getBlockState(origin).getValue(PictureFrameBlock.FACING);
         Direction[] neighbors = facing.getAxis() == Axis.Z
            ? new Direction[]{Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN}
            : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN};
         queue.add(origin);

         while (!queue.isEmpty()) {
            BlockPos pos = queue.removeFirst();
            if (visited.add(pos) && world.hasChunkAt(pos)) {
               BlockEntity var12 = world.getBlockEntity(pos);
               if (var12 instanceof PictureFrameBlockEntity) {
                  PictureFrameBlockEntity frame = (PictureFrameBlockEntity)var12;
                  if (world.getBlockState(pos).is(PictureWallMod.PICTURE_FRAME.get())
                     && world.getBlockState(pos).getValue(PictureFrameBlock.FACING) == facing
                     && frame.getLinkGroup().equals(group)) {
                     positions.add(pos);
                     frames.add(frame);
                     if (positions.size() > 512) {
                        return new FrameConnections.Component(positions, frames, true);
                     }

                     for (Direction direction : neighbors) {
                        BlockPos next = pos.relative(direction);
                        if (!visited.contains(next) && world.hasChunkAt(next)) {
                           queue.addLast(next.immutable());
                        }
                     }
                  }
               }
            }
         }

         return new FrameConnections.Component(positions, frames, false);
      }
   }

   private static boolean areAdjacentInFramePlane(BlockPos first, BlockPos second, Direction facing) {
      int dx = Math.abs(first.getX() - second.getX());
      int dy = Math.abs(first.getY() - second.getY());
      int dz = Math.abs(first.getZ() - second.getZ());
      if (dx + dy + dz != 1) {
         return false;
      } else {
         return facing.getAxis() == Axis.Z ? dz == 0 : dx == 0;
      }
   }

   private static record Component(List<BlockPos> positions, List<PictureFrameBlockEntity> frames, boolean overflow) {
   }
}
