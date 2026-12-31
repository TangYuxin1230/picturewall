package com.rong.picturewall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider.Context;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public class PictureFrameBlockEntityRenderer implements BlockEntityRenderer<PictureFrameBlockEntity> {
   private static final int FULL_BRIGHT = 15728880;

   public PictureFrameBlockEntityRenderer(Context context) {
   }

   public void render(PictureFrameBlockEntity entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
      String source = entity.getSource();
      if (!source.isEmpty()) {
         PictureTextureCache.Texture texture = PictureTextureCache.get(source);
         if (texture != null) {
            Direction facing = (Direction)entity.getBlockState().getValue(PictureFrameBlock.FACING);
            ConnectedFrameLayouts.Layout layout = ConnectedFrameLayouts.get(entity.getLevel(), entity.getBlockPos(), source, entity.getCrop(), facing);
            PictureFrameBlockEntityRenderer.Crop crop = tileCrop(texture.width(), texture.height(), entity.getCrop(), layout, entity.getBlockPos(), facing);
            VertexConsumer consumer = vertexConsumers.getBuffer(RenderType.entityCutoutNoCull(texture.id()));
            renderFace(consumer, matrices, facing, crop, layout, entity.getBlockPos(), 15728880, overlay);
         }
      }
   }

   private static PictureFrameBlockEntityRenderer.Crop tileCrop(
      int imageWidth, int imageHeight, ImageCrop imageCrop, ConnectedFrameLayouts.Layout layout, BlockPos pos, Direction facing
   ) {
      float sourceMinU = (float)imageCrop.left() / 100.0F;
      float sourceMinV = (float)imageCrop.top() / 100.0F;
      float sourceMaxU = 1.0F - (float)imageCrop.right() / 100.0F;
      float sourceMaxV = 1.0F - (float)imageCrop.bottom() / 100.0F;
      float sourceWidth = sourceMaxU - sourceMinU;
      float sourceHeight = sourceMaxV - sourceMinV;
      float imageAspect = (float)imageWidth * sourceWidth / ((float)imageHeight * sourceHeight);
      float targetAspect = (float)layout.width(facing) / (float)layout.height();
      float visibleMinU = sourceMinU;
      float visibleMinV = sourceMinV;
      float visibleMaxU = sourceMaxU;
      float visibleMaxV = sourceMaxV;
      if (imageAspect > targetAspect) {
         float visibleWidth = sourceHeight * targetAspect * (float)imageHeight / (float)imageWidth;
         float offset = (sourceWidth - visibleWidth) / 2.0F;
         visibleMinU = sourceMinU + offset;
         visibleMaxU = visibleMinU + visibleWidth;
      } else if (imageAspect < targetAspect) {
         float visibleHeight = sourceWidth * (float)imageWidth / (targetAspect * (float)imageHeight);
         float offset = (sourceHeight - visibleHeight) / 2.0F;
         visibleMinV = sourceMinV + offset;
         visibleMaxV = visibleMinV + visibleHeight;
      }

      int columns = layout.width(facing);
      int rows = layout.height();
      float minU = visibleMinU + (visibleMaxU - visibleMinU) * (float)layout.column(pos, facing) / (float)columns;
      float maxU = visibleMinU + (visibleMaxU - visibleMinU) * (float)(layout.column(pos, facing) + 1) / (float)columns;
      float minV = visibleMinV + (visibleMaxV - visibleMinV) * (float)layout.row(pos) / (float)rows;
      float maxV = visibleMinV + (visibleMaxV - visibleMinV) * (float)(layout.row(pos) + 1) / (float)rows;
      return new PictureFrameBlockEntityRenderer.Crop(minU, minV, maxU, maxV);
   }

   private static void renderFace(
      VertexConsumer consumer,
      PoseStack matrices,
      Direction facing,
      PictureFrameBlockEntityRenderer.Crop crop,
      ConnectedFrameLayouts.Layout layout,
      BlockPos pos,
      int light,
      int overlay
   ) {
      float minX = 0.03F;
      float maxX = 0.97F;
      float minY = layout.contains(pos.below()) ? 0.0F : 0.03F;
      float maxY = layout.contains(pos.above()) ? 1.0F : 0.97F;
      float minZ = 0.03F;
      float maxZ = 0.97F;

      float plane = switch (facing) {
         case NORTH, WEST -> -0.01F;
         case SOUTH, EAST -> 1.01F;
         default -> throw new IllegalStateException("Picture frames must face horizontally");
      };
      switch (facing) {
         case NORTH:
         case SOUTH:
            minX = layout.contains(pos.west()) ? 0.0F : minX;
            maxX = layout.contains(pos.east()) ? 1.0F : maxX;
            break;
         case WEST:
         case EAST:
            minZ = layout.contains(pos.north()) ? 0.0F : minZ;
            maxZ = layout.contains(pos.south()) ? 1.0F : maxZ;
      }

      switch (facing) {
         case NORTH:
            vertex(consumer, matrices, minX, minY, plane, crop.maxU(), crop.maxV(), Direction.NORTH, light, overlay);
            vertex(consumer, matrices, minX, maxY, plane, crop.maxU(), crop.minV(), Direction.NORTH, light, overlay);
            vertex(consumer, matrices, maxX, maxY, plane, crop.minU(), crop.minV(), Direction.NORTH, light, overlay);
            vertex(consumer, matrices, maxX, minY, plane, crop.minU(), crop.maxV(), Direction.NORTH, light, overlay);
            break;
         case WEST:
            vertex(consumer, matrices, plane, minY, minZ, crop.minU(), crop.maxV(), Direction.WEST, light, overlay);
            vertex(consumer, matrices, plane, maxY, minZ, crop.minU(), crop.minV(), Direction.WEST, light, overlay);
            vertex(consumer, matrices, plane, maxY, maxZ, crop.maxU(), crop.minV(), Direction.WEST, light, overlay);
            vertex(consumer, matrices, plane, minY, maxZ, crop.maxU(), crop.maxV(), Direction.WEST, light, overlay);
            break;
         case SOUTH:
            vertex(consumer, matrices, maxX, minY, plane, crop.maxU(), crop.maxV(), Direction.SOUTH, light, overlay);
            vertex(consumer, matrices, maxX, maxY, plane, crop.maxU(), crop.minV(), Direction.SOUTH, light, overlay);
            vertex(consumer, matrices, minX, maxY, plane, crop.minU(), crop.minV(), Direction.SOUTH, light, overlay);
            vertex(consumer, matrices, minX, minY, plane, crop.minU(), crop.maxV(), Direction.SOUTH, light, overlay);
            break;
         case EAST:
            vertex(consumer, matrices, plane, minY, maxZ, crop.minU(), crop.maxV(), Direction.EAST, light, overlay);
            vertex(consumer, matrices, plane, maxY, maxZ, crop.minU(), crop.minV(), Direction.EAST, light, overlay);
            vertex(consumer, matrices, plane, maxY, minZ, crop.maxU(), crop.minV(), Direction.EAST, light, overlay);
            vertex(consumer, matrices, plane, minY, minZ, crop.maxU(), crop.maxV(), Direction.EAST, light, overlay);
      }
   }

   private static void vertex(
      VertexConsumer consumer, PoseStack matrices, float x, float y, float z, float u, float v, Direction facing, int light, int overlay
   ) {
      consumer.addVertex(matrices.last().pose(), x, y, z)
         .setColor(255, 255, 255, 255)
         .setUv(u, v)
         .setOverlay(overlay)
         .setLight(light)
         .setNormal(matrices.last(), (float)facing.getStepX(), (float)facing.getStepY(), (float)facing.getStepZ());
   }

   private static record Crop(float minU, float minV, float maxU, float maxV) {
   }
}
